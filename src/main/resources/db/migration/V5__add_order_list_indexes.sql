-- Order list without a status filter: a page newest first, from any offset, and the count of a purchase time range.
-- Also the list of a seller, which walks through the newest orders until the page is full.
-- The id makes the sort order unique and lets the database skip to a deep page without reading the table.
CREATE INDEX ix_orders_purchased_at_id ON orders (purchased_at DESC, id DESC);

-- Order list filtered by status: a page newest first, and the count.
CREATE INDEX ix_orders_status_purchased_at_id ON orders (status, purchased_at DESC, id DESC);
