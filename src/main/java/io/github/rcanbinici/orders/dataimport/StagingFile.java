package io.github.rcanbinici.orders.dataimport;

import static io.github.rcanbinici.orders.dataimport.StagingFile.Column.optional;
import static io.github.rcanbinici.orders.dataimport.StagingFile.Column.required;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** The imported CSV files: where each one is loaded and what its columns contain, in file order. */
enum StagingFile {

	ORDERS("olist_orders_dataset.csv", "orders",
			required("order_id", FieldType.ID),
			required("customer_id", FieldType.ID),
			required("order_status", FieldType.ORDER_STATUS),
			required("order_purchase_timestamp", FieldType.TIMESTAMP),
			optional("order_approved_at", FieldType.TIMESTAMP),
			optional("order_delivered_carrier_date", FieldType.TIMESTAMP),
			optional("order_delivered_customer_date", FieldType.TIMESTAMP),
			required("order_estimated_delivery_date", FieldType.TIMESTAMP)),

	CUSTOMERS("olist_customers_dataset.csv", "customers",
			required("customer_id", FieldType.ID),
			required("customer_unique_id", FieldType.ID),
			required("customer_zip_code_prefix", FieldType.ZIP_CODE_PREFIX),
			required("customer_city", FieldType.TEXT),
			required("customer_state", FieldType.STATE)),

	ORDER_ITEMS("olist_order_items_dataset.csv", "order_items",
			required("order_id", FieldType.ID),
			required("order_item_id", FieldType.INTEGER),
			required("product_id", FieldType.ID),
			required("seller_id", FieldType.ID),
			required("shipping_limit_date", FieldType.TIMESTAMP),
			required("price", FieldType.MONEY),
			required("freight_value", FieldType.MONEY)),

	PAYMENTS("olist_order_payments_dataset.csv", "payments",
			required("order_id", FieldType.ID),
			required("payment_sequential", FieldType.INTEGER),
			required("payment_type", FieldType.PAYMENT_TYPE),
			required("payment_installments", FieldType.INTEGER),
			required("payment_value", FieldType.MONEY)),

	PRODUCTS("olist_products_dataset.csv", "products",
			required("product_id", FieldType.ID),
			optional("product_category_name", FieldType.TEXT),
			optional("product_name_lenght", FieldType.INTEGER),
			optional("product_description_lenght", FieldType.INTEGER),
			optional("product_photos_qty", FieldType.INTEGER),
			optional("product_weight_g", FieldType.INTEGER),
			optional("product_length_cm", FieldType.INTEGER),
			optional("product_height_cm", FieldType.INTEGER),
			optional("product_width_cm", FieldType.INTEGER)),

	SELLERS("olist_sellers_dataset.csv", "sellers",
			required("seller_id", FieldType.ID),
			required("seller_zip_code_prefix", FieldType.ZIP_CODE_PREFIX),
			required("seller_city", FieldType.TEXT),
			required("seller_state", FieldType.STATE)),

	CATEGORY_TRANSLATION("product_category_name_translation.csv", "category_translation",
			required("product_category_name", FieldType.TEXT),
			required("product_category_name_english", FieldType.TEXT));

	private final String fileName;

	private final String tableName;

	private final List<Column> columns;

	StagingFile(String fileName, String tableName, Column... columns) {
		this.fileName = fileName;
		this.tableName = tableName;
		this.columns = List.of(columns);
	}

	String fileName() {
		return fileName;
	}

	String qualifiedTableName() {
		return "staging." + tableName;
	}

	List<Column> columns() {
		return columns;
	}

	String stepName() {
		return "load-" + tableName;
	}

	String insertSql() {
		String names = columns.stream().map(Column::name).collect(Collectors.joining(", "));
		String placeholders = String.join(", ", Collections.nCopies(columns.size() + 1, "?"));
		return "INSERT INTO %s (line_number, %s) VALUES (%s)".formatted(qualifiedTableName(), names, placeholders);
	}

	record Column(String name, FieldType type, boolean isRequired) {

		static Column required(String name, FieldType type) {
			return new Column(name, type, true);
		}

		static Column optional(String name, FieldType type) {
			return new Column(name, type, false);
		}

	}

}
