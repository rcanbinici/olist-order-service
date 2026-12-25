\echo '-- page'
EXPLAIN (ANALYZE, BUFFERS)
select o1_0.id,o1_0.approved_at,o1_0.customer_id,o1_0.delivered_to_carrier_at,o1_0.delivered_to_customer_at,o1_0.delivery_zip_code_prefix,o1_0.delivery_city,o1_0.delivery_state,o1_0.estimated_delivery_at,o1_0.purchased_at,o1_0.source_customer_id,o1_0.status,o1_0.version
from orders o1_0 where o1_0.id in ((
	select o2_0.id from orders o2_0 where 1=1
	order by o2_0.purchased_at desc,1 desc offset 0 rows fetch first 20 rows only))
order by o1_0.purchased_at desc,o1_0.id desc;

\echo '-- count'
EXPLAIN (ANALYZE, BUFFERS)
select count(o1_0.id) from orders o1_0 where 1=1;

\echo '-- line totals of a page, the same query for every list'
EXPLAIN (ANALYZE, BUFFERS)
select ol1_0.order_id,count(*),sum((ol1_0.price+ol1_0.freight_value)) from order_line ol1_0 where ol1_0.order_id in (
	'37f183492adb4ce952102634d5aa8f86','473defc0ac04db9fc14d871ab980e9d7','2fe3f335e550190800333bea371f05d6','1f6c594830067e510e93534e3e3d0a2d',
	'654ba98a499a03473f9780e5c7fc227b','652a34a98deb42a4ce9408d3287a100d','2ee25e0dd8185c614dcad9949f0ad0f4','f7af06e40b81950760c190f8309f2e48',
	'a63e4b82c362c488802abe5a133440aa','01c95de6d0852189b4d6b6d32a3c8e0c','4c9904554ffe76f9b6ec64bd4e266778','1b69321f3b6236fe424fdbcdc21ca148',
	'e26c49bee8a495cdc21b67ab5b2d413e','de396a46ff91b76a683f05d1f1f9b2c1','2c1c4a8d435d8080c8e01dae4d7a5af3','6c573838baa815157de3db3fafbd60a5',
	'954c5fe96200cd412c34347e9ae9ef90','76fdd96b734e602ecb2dbeab4a03a865','cdba3ddb2a93c5bb758212a2114cab97','9ae9b5ec8468df37992bd720ed4683f0')
group by ol1_0.order_id;
