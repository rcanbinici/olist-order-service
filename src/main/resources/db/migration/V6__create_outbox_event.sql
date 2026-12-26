-- Transactional outbox: an order change and its event are committed together, and a relay publishes the event later.
CREATE TABLE outbox_event (
    -- The publishing order. Ids are assigned at the insert, not at the commit, so a lower id can become visible after a
    -- higher one. Events of one order are still in the order of its versions, because its changes lock the order row.
    id           bigint       GENERATED ALWAYS AS IDENTITY,
    -- Consumers use it to recognise an event that was published twice. It is also inside the payload.
    event_id     uuid         NOT NULL,
    -- The order id, also the Kafka key: events with the same key keep their order in Kafka.
    aggregate_id varchar(32)  NOT NULL,
    event_type   varchar(64)  NOT NULL,
    -- The complete event with its envelope. jsonb does not keep the order of the keys or white space.
    payload      jsonb        NOT NULL,
    created_at   timestamptz  NOT NULL,
    -- Null until Kafka has acknowledged the event.
    published_at timestamptz,
    CONSTRAINT pk_outbox_event PRIMARY KEY (id),
    CONSTRAINT uq_outbox_event_event_id UNIQUE (event_id)
);

-- The relay's query for the oldest unpublished events, and their count. It stays small, whatever the table holds.
CREATE INDEX ix_outbox_event_unpublished ON outbox_event (id) WHERE published_at IS NULL;
