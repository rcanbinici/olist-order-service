\echo '-- page'
EXPLAIN (ANALYZE, BUFFERS)
select o1_0.id,o1_0.approved_at,o1_0.customer_id,o1_0.delivered_to_carrier_at,o1_0.delivered_to_customer_at,o1_0.delivery_zip_code_prefix,o1_0.delivery_city,o1_0.delivery_state,o1_0.estimated_delivery_at,o1_0.purchased_at,o1_0.source_customer_id,o1_0.status,o1_0.version
from orders o1_0 where 1=1
order by o1_0.purchased_at desc,o1_0.id desc offset 0 rows fetch first 20 rows only;

\echo '-- count'
EXPLAIN (ANALYZE, BUFFERS)
select count(o1_0.id) from orders o1_0 where 1=1;

\echo '-- lines of one order, repeated for every order of the page'
EXPLAIN (ANALYZE, BUFFERS)
select l1_0.order_id,l1_0.line_number,l1_0.freight_value,l1_0.price,l1_0.product_id,l1_0.seller_id,l1_0.shipping_limit_at
from order_line l1_0 where l1_0.order_id='54282e97f61c23b78330c15b154c867d' order by l1_0.line_number;
