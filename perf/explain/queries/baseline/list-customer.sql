\echo '-- page'
EXPLAIN (ANALYZE, BUFFERS)
select o1_0.id,o1_0.approved_at,o1_0.customer_id,o1_0.delivered_to_carrier_at,o1_0.delivered_to_customer_at,o1_0.delivery_zip_code_prefix,o1_0.delivery_city,o1_0.delivery_state,o1_0.estimated_delivery_at,o1_0.purchased_at,o1_0.source_customer_id,o1_0.status,o1_0.version
from orders o1_0 where o1_0.customer_id='8d50f5eadf50201ccdcedfb9e2ac8455'
order by o1_0.purchased_at desc,o1_0.id desc offset 0 rows fetch first 20 rows only;

\echo '-- no count query: the first page is not full'
