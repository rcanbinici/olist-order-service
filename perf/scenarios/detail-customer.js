import { fetchToken, getOrder, ownOrderIds } from '../lib/api.js';
import { warmupThenMeasure } from '../lib/scenario.js';

export { handleSummary } from '../lib/scenario.js';

export const options = warmupThenMeasure();

export function setup() {
	const token = fetchToken('customer1');
	return { token, ids: ownOrderIds(token) };
}

export default function ({ token, ids }) {
	getOrder(token, ids[Math.floor(Math.random() * ids.length)]);
}
