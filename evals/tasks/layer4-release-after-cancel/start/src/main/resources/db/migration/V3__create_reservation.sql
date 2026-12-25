CREATE TABLE t_reservation (
    order_id BIGINT PRIMARY KEY,
    sku      VARCHAR(64) NOT NULL,
    quantity INT         NOT NULL,
    status   VARCHAR(16) NOT NULL,
    version  BIGINT      NOT NULL DEFAULT 0
);
