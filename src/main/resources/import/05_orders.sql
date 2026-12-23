-- Source times are local to Sao Paulo. The zone name applies the 2016-2018 daylight saving rules.
INSERT INTO orders (id, customer_id, source_customer_id, status, purchased_at, approved_at,
                    delivered_to_carrier_at, delivered_to_customer_at, estimated_delivery_at,
                    delivery_zip_code_prefix, delivery_city, delivery_state, version)
SELECT o.order_id,
       c.customer_unique_id,
       o.customer_id,
       o.order_status,
       o.order_purchase_timestamp::timestamp AT TIME ZONE 'America/Sao_Paulo',
       NULLIF(o.order_approved_at, '')::timestamp AT TIME ZONE 'America/Sao_Paulo',
       NULLIF(o.order_delivered_carrier_date, '')::timestamp AT TIME ZONE 'America/Sao_Paulo',
       NULLIF(o.order_delivered_customer_date, '')::timestamp AT TIME ZONE 'America/Sao_Paulo',
       o.order_estimated_delivery_date::timestamp AT TIME ZONE 'America/Sao_Paulo',
       c.customer_zip_code_prefix,
       c.customer_city,
       c.customer_state,
       0
FROM staging.orders o
JOIN staging.customers c ON c.customer_id = o.customer_id
ON CONFLICT DO NOTHING;
