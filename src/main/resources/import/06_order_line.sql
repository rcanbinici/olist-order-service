-- The joins leave out lines whose order, product or seller was rejected; the report counts them.
INSERT INTO order_line (order_id, line_number, product_id, seller_id, shipping_limit_at, price, freight_value)
SELECT i.order_id,
       i.order_item_id::integer,
       i.product_id,
       i.seller_id,
       i.shipping_limit_date::timestamp AT TIME ZONE 'America/Sao_Paulo',
       i.price::numeric(12, 2),
       i.freight_value::numeric(12, 2)
FROM staging.order_items i
JOIN orders o ON o.id = i.order_id
JOIN product p ON p.id = i.product_id
JOIN seller s ON s.id = i.seller_id
ON CONFLICT DO NOTHING;
