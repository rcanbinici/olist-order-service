-- Idempotency keys of POST /api/orders: a request that is repeated with the same key gets the order of the first one.
CREATE TABLE idempotency_key (
    -- The subject of the caller's token. A key belongs to its caller, so two callers can use the same one.
    caller              varchar(255) NOT NULL,
    idempotency_key     varchar(255) NOT NULL,
    -- SHA-256 of the request in hex. It tells a repeated request from a different one that reuses the key.
    request_fingerprint char(64)     NOT NULL,
    order_id            varchar(32)  NOT NULL,
    -- Decides when the key is forgotten.
    created_at          timestamptz  NOT NULL,
    -- Two requests with the same key at the same time meet here: the second insert waits for the first transaction.
    CONSTRAINT pk_idempotency_key PRIMARY KEY (caller, idempotency_key),
    -- Deferred to the commit, because the key is inserted before its order: a repeated request should find out before it
    -- does any work.
    CONSTRAINT fk_idempotency_key_order FOREIGN KEY (order_id) REFERENCES orders (id) DEFERRABLE INITIALLY DEFERRED
);

-- For the cleanup of expired keys. There is no index on order_id: orders are never deleted, and nothing searches by it.
CREATE INDEX ix_idempotency_key_created_at ON idempotency_key (created_at);
