-- The join leaves out payments whose order was rejected; the report counts them.
INSERT INTO payment (order_id, sequence, type, installments, amount)
SELECT p.order_id,
       p.payment_sequential::integer,
       p.payment_type,
       p.payment_installments::integer,
       p.payment_value::numeric(12, 2)
FROM staging.payments p
JOIN orders o ON o.id = p.order_id
ON CONFLICT DO NOTHING;
