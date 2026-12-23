CREATE TABLE orders (
    id                       varchar(32)  NOT NULL,
    customer_id              varchar(32)  NOT NULL,
    -- Olist's per-order customer_id; null for orders that do not come from the dataset.
    source_customer_id       varchar(32),
    status                   varchar(20)  NOT NULL,
    purchased_at             timestamptz  NOT NULL,
    approved_at              timestamptz,
    delivered_to_carrier_at  timestamptz,
    delivered_to_customer_at timestamptz,
    estimated_delivery_at    timestamptz,
    delivery_zip_code_prefix varchar(5)   NOT NULL,
    delivery_city            varchar(100) NOT NULL,
    delivery_state           varchar(2)   NOT NULL,
    version                  bigint       NOT NULL DEFAULT 0,
    CONSTRAINT pk_orders PRIMARY KEY (id),
    CONSTRAINT fk_orders_customer FOREIGN KEY (customer_id) REFERENCES customer (id),
    CONSTRAINT uq_orders_source_customer_id UNIQUE (source_customer_id),
    CONSTRAINT ck_orders_status CHECK (status IN (
        'created', 'approved', 'invoiced', 'processing', 'shipped', 'delivered', 'canceled', 'unavailable'))
);

CREATE INDEX ix_orders_customer_id_purchased_at ON orders (customer_id, purchased_at DESC);

CREATE TABLE order_line (
    order_id          varchar(32)    NOT NULL,
    line_number       integer        NOT NULL,
    product_id        varchar(32)    NOT NULL,
    seller_id         varchar(32)    NOT NULL,
    shipping_limit_at timestamptz,
    price             numeric(12, 2) NOT NULL,
    freight_value     numeric(12, 2) NOT NULL,
    CONSTRAINT pk_order_line PRIMARY KEY (order_id, line_number),
    CONSTRAINT fk_order_line_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_order_line_product FOREIGN KEY (product_id) REFERENCES product (id),
    CONSTRAINT fk_order_line_seller FOREIGN KEY (seller_id) REFERENCES seller (id),
    CONSTRAINT ck_order_line_price CHECK (price >= 0),
    CONSTRAINT ck_order_line_freight_value CHECK (freight_value >= 0)
);

CREATE INDEX ix_order_line_product_id ON order_line (product_id);
CREATE INDEX ix_order_line_seller_id ON order_line (seller_id);

CREATE TABLE payment (
    order_id     varchar(32)    NOT NULL,
    sequence     integer        NOT NULL,
    type         varchar(20)    NOT NULL,
    installments integer        NOT NULL,
    amount       numeric(12, 2) NOT NULL,
    CONSTRAINT pk_payment PRIMARY KEY (order_id, sequence),
    CONSTRAINT fk_payment_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT ck_payment_type CHECK (type IN ('credit_card', 'boleto', 'voucher', 'debit_card', 'not_defined')),
    CONSTRAINT ck_payment_installments CHECK (installments >= 0),
    CONSTRAINT ck_payment_amount CHECK (amount >= 0)
);
