import { check } from 'k6';
import http from 'k6/http';
import { Rate } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const TOKEN_URL =
	__ENV.TOKEN_URL || 'http://localhost:8180/realms/olist/protocol/openid-connect/token';

/** The share of requests with a failed check; a response other than 200 fails too. */
export const requestErrors = new Rate('request_errors');

/** The fixed request of each list scenario, shared with snapshot.py. */
export const listRequests = JSON.parse(open('./requests.json'));

/** The demo passwords follow one pattern, see README "Security". The token is valid for five minutes. */
export function fetchToken(username) {
	const response = http.post(TOKEN_URL, {
		grant_type: 'password',
		client_id: 'olist-dev-cli',
		username,
		password: `${username}-dev-only`,
	});
	if (response.status !== 200) {
		throw new Error(`No token for ${username}: ${response.status} ${response.error}`);
	}
	return response.json('access_token');
}

export function getOrder(token, id, tags = {}) {
	// Without a fixed name every order id would become a metric series of its own.
	const response = get(token, `/api/orders/${id}`, { ...tags, name: 'GET /api/orders/{id}' });
	record(response, (body) => body.id === id, tags);
}

export function listOrders(token, path, tags = {}) {
	const response = get(token, path, { ...tags, name: 'GET /api/orders' });
	record(response, (body) => body.content.length > 0 && body.content[0].id.length === 32, tags);
}

/**
 * Order ids from evenly spaced pages of the whole list, for an admin. The list has a stable order, so every run
 * gets the same ids as long as no order is added.
 */
export function sampleOrderIds(token, count) {
	const pageSize = 20;
	const pages = count / pageSize;
	const step = Math.floor(readPage(token, 0, pageSize).page.totalPages / pages);
	const ids = [];
	for (let i = 0; i < pages; i++) {
		ids.push(...readPage(token, i * step, pageSize).content.map((order) => order.id));
	}
	return ids;
}

/** All order ids the caller may see; only for callers with at most 100 orders. */
export function ownOrderIds(token) {
	return readPage(token, 0, 100).content.map((order) => order.id);
}

function readPage(token, page, size) {
	const response = get(token, `/api/orders?page=${page}&size=${size}`, { name: 'setup' });
	if (response.status !== 200) {
		throw new Error(`Cannot list orders: ${response.status} ${response.error}`);
	}
	return response.json();
}

function get(token, path, tags) {
	return http.get(BASE_URL + path, {
		headers: { Authorization: `Bearer ${token}` },
		tags,
		timeout: '20s',
	});
}

function record(response, hasExpectedBody, tags) {
	const passed = check(
		response,
		{
			'status is 200': (r) => r.status === 200,
			'body is as expected': (r) => {
				try {
					return hasExpectedBody(r.json());
				} catch {
					return false;
				}
			},
		},
		tags,
	);
	requestErrors.add(!passed, tags);
}
