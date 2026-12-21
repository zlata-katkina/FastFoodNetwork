CREATE DATABASE IF NOT EXISTS fastfood;
CREATE TABLE IF NOT EXISTS fastfood.completed_order_facts
(
    order_id UInt64,
    completed_at DateTime64(3, 'UTC'),
    total Decimal(14, 2)
)
ENGINE = MergeTree
ORDER BY (order_id, completed_at);
CREATE VIEW IF NOT EXISTS fastfood.CompletedOrdersStats AS
SELECT order_id, min(completed_at) AS issued_at, max(total) AS amount
FROM fastfood.completed_order_facts
GROUP BY order_id;
