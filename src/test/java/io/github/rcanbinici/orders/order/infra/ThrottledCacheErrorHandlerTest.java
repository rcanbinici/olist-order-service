package io.github.rcanbinici.orders.order.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCache;

@ExtendWith(OutputCaptureExtension.class)
class ThrottledCacheErrorHandlerTest {

	private static final Instant START = Instant.parse("2026-01-15T12:00:00Z");

	private final Clock clock = mock();

	private final Cache cache = new ConcurrentMapCache("orderDetails");

	private final ThrottledCacheErrorHandler handler = new ThrottledCacheErrorHandler(clock);

	@Test
	void warnsAtMostOncePerMinute(CapturedOutput output) {
		failAt(START, "first");
		failAt(START.plusSeconds(1), "second");
		failAt(START.plusSeconds(59), "third");
		failAt(START.plusSeconds(60), "fourth");
		failAt(START.plusSeconds(61), "fifth");

		assertThat(output).contains("first", "fourth").doesNotContain("second", "third", "fifth");
	}

	@Test
	void aLaterOutageIsVisibleToo(CapturedOutput output) {
		failAt(START, "first-outage");
		failAt(START.plusSeconds(86_400), "second-outage");

		assertThat(output).contains("first-outage", "second-outage");
	}

	/** Every kind of cache operation is ignored and shares one limit. */
	@Test
	void ignoresEveryKindOfError(CapturedOutput output) {
		given(clock.instant()).willReturn(START);
		RuntimeException error = new IllegalStateException("redis is down");

		handler.handleCacheGetError(error, cache, "get-key");
		handler.handleCachePutError(error, cache, "put-key", "value");
		handler.handleCacheEvictError(error, cache, "evict-key");
		handler.handleCacheClearError(error, cache);

		assertThat(output).containsOnlyOnce("continues without the cache").contains("get-key").doesNotContain("put-key", "evict-key");
	}

	private void failAt(Instant time, String key) {
		given(clock.instant()).willReturn(time);
		handler.handleCacheGetError(new IllegalStateException("redis is down"), cache, key);
	}

}
