package io.github.rcanbinici.orders.order.infra;

import java.time.Clock;
import java.time.Duration;

import io.github.rcanbinici.orders.order.application.OrderDetail;
import io.github.rcanbinici.orders.order.application.OrderDetailReader;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

/**
 * Keeps order details in Redis. The cache is optional: without Redis every read goes to the database.
 * <p>
 * The cache runs outside the transaction. A hit then needs no database connection, and a status change evicts after its
 * commit. Evicting earlier would let a concurrent read put the old state back. A much smaller race remains and is
 * accepted; docs/performance.md explains it.
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching(order = Ordered.LOWEST_PRECEDENCE - 1)
class OrderCacheConfiguration implements CachingConfigurer {

	private static final Duration TIME_TO_LIVE = Duration.ofMinutes(10);

	@Bean
	RedisCacheManagerBuilderCustomizer orderDetailsCache(RedisConnectionFactory connectionFactory) {
		RedisCacheConfiguration orderDetails = RedisCacheConfiguration.defaultCacheConfig()
			.entryTtl(TIME_TO_LIVE)
			.disableCachingNullValues()
			.serializeValuesWith(
					SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(OrderDetail.class)));
		return builder -> builder
			// By default Redis is written in the background: a status change could then be answered before its old
			// state is evicted, and a failed eviction would go unnoticed.
			.cacheWriter(RedisCacheWriter.create(connectionFactory, writer -> writer.immediateWrites()))
			.withCacheConfiguration(OrderDetailReader.CACHE, orderDetails)
			.disableCreateOnMissingCache()
			// If a caller has its own transaction around a status change, evict after that one.
			.transactionAware();
	}

	/** Fails at once while Redis is down. By default commands wait for the connection to come back. */
	@Bean
	LettuceClientOptionsBuilderCustomizer rejectCommandsWhileDisconnected() {
		return options -> options.disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS);
	}

	@Override
	public CacheErrorHandler errorHandler() {
		return new ThrottledCacheErrorHandler(Clock.systemUTC());
	}

}
