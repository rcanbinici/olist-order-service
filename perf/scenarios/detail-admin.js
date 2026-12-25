import { fetchToken, getOrder, sampleOrderIds } from '../lib/api.js';
import { warmupThenMeasure } from '../lib/scenario.js';

export { handleSummary } from '../lib/scenario.js';

export const options = warmupThenMeasure();

export function setup() {
	const token = fetchToken('admin1');
	return { token, ids: sampleOrderIds(token, 1000) };
}

export default function ({ token, ids }) {
	getOrder(token, ids[Math.floor(Math.random() * ids.length)]);
}
