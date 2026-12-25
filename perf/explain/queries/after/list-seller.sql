\echo '-- page'
EXPLAIN (ANALYZE, BUFFERS)
select o1_0.id,o1_0.approved_at,o1_0.customer_id,o1_0.delivered_to_carrier_at,o1_0.delivered_to_customer_at,o1_0.delivery_zip_code_prefix,o1_0.delivery_city,o1_0.delivery_state,o1_0.estimated_delivery_at,o1_0.purchased_at,o1_0.source_customer_id,o1_0.status,o1_0.version
from orders o1_0 where o1_0.id in ((
	select o2_0.id from orders o2_0 where exists(select 1 from order_line ol1_0 where ol1_0.order_id=o2_0.id and ol1_0.seller_id='6560211a19b47992c3666cc44a7e94c0')
	order by o2_0.purchased_at desc,1 desc offset 0 rows fetch first 20 rows only))
order by o1_0.purchased_at desc,o1_0.id desc;

\echo '-- count'
EXPLAIN (ANALYZE, BUFFERS)
select count(o1_0.id) from orders o1_0 where exists(select 1 from order_line ol1_0 where ol1_0.order_id=o1_0.id and ol1_0.seller_id='6560211a19b47992c3666cc44a7e94c0');
