// Finds the highest rate an endpoint group can serve with p95 < 200 ms and errors < 1 %.
// k6 run -e GROUP=detail|list-all -e STEPS=10,20,30 perf/ramp.js
import exec from 'k6/execution';
import { fetchToken, getOrder, listOrders, listRequests, sampleOrderIds } from './lib/api.js';

const MAX_P95_MS = 200;
const MAX_ERROR_RATE = 0.01;
// A step that sends less than this share of its rate is overloaded: all VUs were waiting for responses.
const MIN_SENT = 0.98;

const GROUP = __ENV.GROUP;
const STEPS = (__ENV.STEPS || '').split(',').map(Number);
const STEP_SECONDS = Number(__ENV.STEP_SECONDS || 20);
const WARMUP_SECONDS = Number(__ENV.WARMUP_SECONDS || 30);

if (!['detail', 'list-all'].includes(GROUP) || !STEPS.every((rate) => rate > 0)) {
	throw new Error('Set GROUP to detail or list-all, and STEPS to rising rates such as 10,20,30');
}
if (WARMUP_SECONDS + STEPS.length * STEP_SECONDS > 240) {
	throw new Error('A run must finish within 4 minutes: the access token lives for 5');
}

const thresholds = {};
for (const rate of STEPS) {
	// k6 reports a metric per tag only if it has a threshold. These always pass.
	thresholds[`http_req_duration{step:${rate}}`] = ['max>=0'];
	thresholds[`http_reqs{step:${rate}}`] = ['count>=0'];
	thresholds[`request_errors{step:${rate}}`] = ['rate>=0'];
}

export const options = {
	scenarios: {
		ramp: {
			executor: 'ramping-arrival-rate',
			startRate: STEPS[0],
			timeUnit: '1s',
			preAllocatedVUs: Number(__ENV.VUS || 200),
			// Each rate is reached at once and then held, so every step measures one rate.
			stages: [
				{ target: STEPS[0], duration: `${WARMUP_SECONDS}s` },
				...STEPS.flatMap((rate) => [
					{ target: rate, duration: '0s' },
					{ target: rate, duration: `${STEP_SECONDS}s` },
				]),
			],
		},
	},
	summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
	thresholds,
};

export function setup() {
	const token = fetchToken('admin1');
	return { token, ids: GROUP === 'detail' ? sampleOrderIds(token, 1000) : [] };
}

export default function ({ token, ids }) {
	const tags = { step: currentStep() };
	if (GROUP === 'detail') {
		getOrder(token, ids[Math.floor(Math.random() * ids.length)], tags);
	} else {
		listOrders(token, listRequests['list-all'].path, tags);
	}
}

function currentStep() {
	const seconds = (Date.now() - exec.scenario.startTime) / 1000 - WARMUP_SECONDS;
	if (seconds < 0) {
		return 'warmup';
	}
	return String(STEPS[Math.min(Math.floor(seconds / STEP_SECONDS), STEPS.length - 1)]);
}

export function handleSummary(data) {
	const lines = ['| Rate | Sent/s | p50 ms | p95 ms | p99 ms | Errors | OK |', '|---:|---:|---:|---:|---:|---:|---|'];
	let highest = 0;
	let allPassed = true;
	for (const rate of STEPS) {
		const values = (metric) => data.metrics[`${metric}{step:${rate}}`].values;
		const duration = values('http_req_duration');
		const sent = values('http_reqs').count / STEP_SECONDS;
		const errors = values('request_errors').rate;
		const passed = duration['p(95)'] < MAX_P95_MS && errors < MAX_ERROR_RATE && sent >= rate * MIN_SENT;
		// A pass after a failed step does not count.
		allPassed = allPassed && passed;
		if (allPassed) {
			highest = rate;
		}
		const cells = [rate, sent.toFixed(1), duration.med.toFixed(1), duration['p(95)'].toFixed(1),
			duration['p(99)'].toFixed(1), `${(errors * 100).toFixed(2)} %`, passed ? 'yes' : 'no'];
		lines.push(`| ${cells.join(' | ')} |`);
	}
	const report = `${lines.join('\n')}\n\n${GROUP}: highest rate within the limits is ${highest}/s\n`;
	const output = { stdout: report };
	if (__ENV.RESULT_FILE) {
		output[__ENV.RESULT_FILE] = report;
	}
	return output;
}
