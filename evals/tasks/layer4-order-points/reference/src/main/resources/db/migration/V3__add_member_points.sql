ALTER TABLE t_order ADD COLUMN points BIGINT NOT NULL DEFAULT 0;

CREATE TABLE t_member (
    id          BIGINT PRIMARY KEY,
    points      BIGINT NOT NULL,
    version     BIGINT NOT NULL DEFAULT 0,
    create_time TIMESTAMP,
    update_time TIMESTAMP
);
