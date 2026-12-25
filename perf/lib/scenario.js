import { fetchToken, listOrders, listRequests } from './api.js';

const WARMUP_SECONDS = Number(__ENV.WARMUP_SECONDS || 30);
const MEASURED_SECONDS = Number(__ENV.MEASURED_SECONDS || 90);
const RATE = Number(__ENV.RATE);
const VUS = Number(__ENV.VUS || 100);

/** A warm-up and a measured stage at the same constant rate. Only the measured stage is reported. */
export function warmupThenMeasure() {
	if (!(RATE > 0)) {
		throw new Error('Set RATE to the number of requests per second');
	}
	if (WARMUP_SECONDS + MEASURED_SECONDS > 240) {
		throw new Error('A run must finish within 4 minutes: the access token lives for 5');
	}
	const stage = (phase, startSeconds, seconds) => ({
		executor: 'constant-arrival-rate',
		rate: RATE,
		timeUnit: '1s',
		startTime: `${startSeconds}s`,
		duration: `${seconds}s`,
		// All VUs exist from the start. If they are all busy, k6 drops iterations, which shows overload.
		preAllocatedVUs: VUS,
		tags: { phase },
	});
	return {
		scenarios: {
			warmup: stage('warmup', 0, WARMUP_SECONDS),
			measured: stage('measured', WARMUP_SECONDS, MEASURED_SECONDS),
		},
		summaryTrendStats: ['min', 'med', 'avg', 'p(95)', 'p(99)', 'max'],
		// k6 reports a metric per tag only if it has a threshold. These always pass.
		thresholds: {
			'http_req_duration{phase:measured}': ['max>=0'],
			'http_reqs{phase:measured}': ['count>=0'],
			'request_errors{phase:measured}': ['rate>=0'],
			'dropped_iterations{phase:measured}': ['count>=0'],
		},
	};
}

/** The setup and test functions of a scenario that repeats one list request. */
export function listScenario(name) {
	const { user, path } = listRequests[name];
	return {
		setup: () => ({ token: fetchToken(user) }),
		run: ({ token }) => listOrders(token, path),
	};
}

export function handleSummary(data) {
	// The setup data contains the access token, which must not end up in a file.
	const { setup_data: _, ...summary } = data;
	summary.run = { rate: RATE, warmupSeconds: WARMUP_SECONDS, measuredSeconds: MEASURED_SECONDS };

	const value = (metric, key) => data.metrics[`${metric}{phase:measured}`].values[key];
	const line = [
		`${(value('http_reqs', 'count') / MEASURED_SECONDS).toFixed(1)} req/s`,
		`p50 ${value('http_req_duration', 'med').toFixed(1)} ms`,
		`p95 ${value('http_req_duration', 'p(95)').toFixed(1)} ms`,
		`p99 ${value('http_req_duration', 'p(99)').toFixed(1)} ms`,
		`errors ${(value('request_errors', 'rate') * 100).toFixed(2)} %`,
		`dropped ${value('dropped_iterations', 'count')}`,
	].join(', ');

	const output = { stdout: `${line}\n` };
	if (__ENV.RESULT_FILE) {
		output[__ENV.RESULT_FILE] = JSON.stringify(summary, null, 2);
	}
	return output;
}
