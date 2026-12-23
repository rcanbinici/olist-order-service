-- One row per real person, with the address of their most recent order.
-- The text timestamps sort chronologically; the order id makes ties deterministic.
INSERT INTO customer (id, zip_code_prefix, city, state)
SELECT DISTINCT ON (c.customer_unique_id)
       c.customer_unique_id, c.customer_zip_code_prefix, c.customer_city, c.customer_state
FROM staging.customers c
JOIN staging.orders o ON o.customer_id = c.customer_id
ORDER BY c.customer_unique_id, o.order_purchase_timestamp DESC, o.order_id
ON CONFLICT DO NOTHING;
