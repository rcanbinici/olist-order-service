package io.github.rcanbinici.replayer;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.LongAdder;

/** Sends a request again after a connection error, a 429 or a 5xx. Every other answer goes back to the caller. */
class RetryingHttp {

	/** With the waits in between, a restart of the service of about a minute does not stop the replay. */
	static final int MAX_ATTEMPTS = 8;

	private static final Duration FIRST_WAIT = Duration.ofMillis(500);

	private final HttpClient client;

	private final RateLimit rateLimit;

	private final Time time;

	private final LongAdder requests = new LongAdder();

	RetryingHttp(HttpClient client, RateLimit rateLimit, Time time) {
		this.client = client;
		this.rateLimit = rateLimit;
		this.time = time;
	}

	HttpResponse<String> send(HttpRequest request) throws InterruptedException {
		String problem = "";
		for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
			if (attempt > 1) {
				time.sleep(waitBefore(attempt));
			}
			rateLimit.acquire();
			requests.increment();
			try {
				HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
				if (response.statusCode() != 429 && response.statusCode() < 500) {
					return response;
				}
				problem = "the answer was " + response.statusCode();
			}
			catch (IOException ex) {
				problem = ex.toString();
			}
		}
		throw new ReplayException("%s %s failed %d times; the last time %s".formatted(request.method(), request.uri(),
				MAX_ATTEMPTS, problem));
	}

	/** The number of requests sent so far, with every repetition. */
	long requests() {
		return requests.sum();
	}

	/** Doubles from half a second to 32 seconds, about a minute in total. */
	static Duration waitBefore(int attempt) {
		return FIRST_WAIT.multipliedBy(1L << (attempt - 2));
	}

}
