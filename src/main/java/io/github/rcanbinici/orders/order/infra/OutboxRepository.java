package io.github.rcanbinici.orders.order.infra;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import io.github.rcanbinici.orders.order.application.Outbox;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The outbox table in plain SQL, because the relay needs a PostgreSQL lock and batch updates rather than entities. It
 * takes part in the JPA transaction of the caller.
 */
@Repository
class OutboxRepository implements Outbox {

	/** Any number that no other advisory lock in this database uses. */
	static final long RELAY_LOCK = 7_301_946_250_118_334_201L;

	private static final int BACKLOG_TIMEOUT_SECONDS = 2;

	private final JdbcClient jdbc;

	OutboxRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void append(UUID eventId, String aggregateId, String eventType, String payload, Instant createdAt) {
		jdbc.sql("""
				INSERT INTO outbox_event (event_id, aggregate_id, event_type, payload, created_at)
				VALUES (:eventId, :aggregateId, :eventType, CAST(:payload AS jsonb), :createdAt)
				""")
			.param("eventId", eventId)
			.param("aggregateId", aggregateId)
			.param("eventType", eventType)
			.param("payload", payload)
			.param("createdAt", utc(createdAt))
			.update();
	}

	/** Returns false at once if another instance holds the lock. It is released when the transaction ends. */
	boolean tryLockForRelay() {
		return jdbc.sql("SELECT pg_try_advisory_xact_lock(:key)").param("key", RELAY_LOCK).query(Boolean.class).single();
	}

	/**
	 * The oldest unpublished events. This must not become "every id above the last published one": ids are assigned at the
	 * insert, so a transaction with a lower id can commit after one with a higher id, and its event would be skipped for
	 * ever.
	 */
	List<OutboxEvent> findUnpublished(int limit) {
		return jdbc.sql("""
				SELECT id, event_id, aggregate_id, event_type, payload
				FROM outbox_event
				WHERE published_at IS NULL
				ORDER BY id
				LIMIT :limit
				""").param("limit", limit).query(OutboxEvent.class).list();
	}

	void markPublished(Collection<Long> ids, Instant publishedAt) {
		if (ids.isEmpty()) {
			return;
		}
		jdbc.sql("UPDATE outbox_event SET published_at = :publishedAt WHERE id IN (:ids)")
			.param("publishedAt", utc(publishedAt))
			.param("ids", ids)
			.update();
	}

	/** Deletes at most this many events and returns how many it deleted. */
	int deletePublishedBefore(Instant limit, int maxRows) {
		return jdbc.sql("""
				DELETE FROM outbox_event
				WHERE id IN (SELECT id FROM outbox_event WHERE published_at < :limit ORDER BY id LIMIT :maxRows)
				""").param("limit", utc(limit)).param("maxRows", maxRows).update();
	}

	/** Needs no lock, so it also works while a relay is publishing. */
	Backlog findBacklog() {
		return jdbc.sql("""
				SELECT count(*) AS events, min(created_at) AS oldest
				FROM outbox_event
				WHERE published_at IS NULL
				""")
			.withQueryTimeout(BACKLOG_TIMEOUT_SECONDS)
			.query((row, number) -> {
				OffsetDateTime oldest = row.getObject("oldest", OffsetDateTime.class);
				return new Backlog(row.getLong("events"), oldest == null ? null : oldest.toInstant());
			})
			.single();
	}

	/**
	 * The events that are not published yet.
	 *
	 * @param oldest when the oldest of them was created; null if there are none
	 */
	record Backlog(long events, Instant oldest) {
	}

	// The PostgreSQL driver does not accept an Instant.
	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
