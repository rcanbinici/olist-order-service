package io.github.rcanbinici.orders.order.infra;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import io.github.rcanbinici.orders.order.application.IdempotencyKeys;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The idempotency keys in plain SQL, because JPA has no INSERT ... ON CONFLICT. It takes part in the JPA transaction of
 * the caller.
 */
@Repository
class IdempotencyKeyRepository implements IdempotencyKeys {

	private final JdbcClient jdbc;

	IdempotencyKeyRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean tryInsert(String caller, String key, String requestFingerprint, String orderId, Instant createdAt) {
		return jdbc.sql("""
				INSERT INTO idempotency_key (caller, idempotency_key, request_fingerprint, order_id, created_at)
				VALUES (:caller, :key, :requestFingerprint, :orderId, :createdAt)
				ON CONFLICT (caller, idempotency_key) DO NOTHING
				""")
			.param("caller", caller)
			.param("key", key)
			.param("requestFingerprint", requestFingerprint)
			.param("orderId", orderId)
			.param("createdAt", utc(createdAt))
			.update() == 1;
	}

	@Override
	public Optional<StoredKey> find(String caller, String key) {
		return jdbc.sql("""
				SELECT request_fingerprint, order_id
				FROM idempotency_key
				WHERE caller = :caller AND idempotency_key = :key
				""").param("caller", caller).param("key", key).query(StoredKey.class).optional();
	}

	@Override
	public void deleteIfCreatedBefore(String caller, String key, Instant limit) {
		jdbc.sql("""
				DELETE FROM idempotency_key
				WHERE caller = :caller AND idempotency_key = :key AND created_at < :limit
				""").param("caller", caller).param("key", key).param("limit", utc(limit)).update();
	}

	/** Deletes at most this many keys and returns how many it deleted. */
	int deleteCreatedBefore(Instant limit, int maxRows) {
		return jdbc.sql("""
				DELETE FROM idempotency_key
				WHERE (caller, idempotency_key) IN (
				    SELECT caller, idempotency_key
				    FROM idempotency_key
				    WHERE created_at < :limit
				    ORDER BY created_at
				    LIMIT :maxRows)
				""").param("limit", utc(limit)).param("maxRows", maxRows).update();
	}

	// The PostgreSQL driver does not accept an Instant.
	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
