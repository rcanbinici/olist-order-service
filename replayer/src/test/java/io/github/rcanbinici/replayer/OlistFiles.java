package io.github.rcanbinici.replayer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Small made-up files in the format of the Olist data, with quoted and unquoted values in the same column. */
final class OlistFiles {

	private OlistFiles() {
	}

	/** Three orders that can be replayed (o1, o3, o4) and one without items (o2); o4 is the first in the file. */
	static Path writeTo(Path directory) throws IOException {
		Files.writeString(directory.resolve("olist_orders_dataset.csv"), """
				"order_id","customer_id","order_status","order_purchase_timestamp","order_approved_at",\
				"order_delivered_carrier_date","order_delivered_customer_date","order_estimated_delivery_date"
				o4,c4,canceled,2017-05-03 00:00:00,2017-05-03 01:00:00,,,2017-06-01 00:00:00
				"o1",c1,delivered,2017-05-01 00:00:00,"2017-05-01 01:00:00",2017-05-02 00:00:00,2017-05-04 00:00:00,\
				2017-06-01 00:00:00
				o2,"c2",unavailable,2017-05-01 12:00:00,2017-05-01 13:00:00,,,2017-06-01 00:00:00
				o3,c3,"shipped",2017-05-02 23:59:59,2017-05-03 00:00:00,2017-05-04 00:00:00,,2017-06-01 00:00:00
				""");
		Files.writeString(directory.resolve("olist_customers_dataset.csv"), """
				"customer_id","customer_unique_id","customer_zip_code_prefix","customer_city","customer_state"
				"c1",person1,"01001","sao paulo, centro",SP
				c2,"person2","01001",sao paulo,SP
				c3,person1,"01001",sao paulo,SP
				c4,person4,"01001",sao paulo,SP
				""");
		Files.writeString(directory.resolve("olist_order_items_dataset.csv"), """
				"order_id","order_item_id","product_id","seller_id","shipping_limit_date","price","freight_value"
				o1,2,"product2",seller1,2017-05-05 00:00:00,20.00,1.50
				"o1",1,product1,"seller1",2017-05-05 00:00:00,10.00,1.00
				o3,1,product1,seller1,2017-05-05 00:00:00,10.00,1.00
				o4,1,product1,seller1,2017-05-05 00:00:00,10.00,1.00
				""");
		Files.writeString(directory.resolve("olist_order_payments_dataset.csv"), """
				"order_id","payment_sequential","payment_type","payment_installments","payment_value"
				o1,2,voucher,1,2.50
				o1,1,"credit_card",3,30.00
				o2,1,boleto,1,5.00
				"o3",1,boleto,1,11.00
				o4,1,boleto,1,11.00
				""");
		return directory;
	}

}
