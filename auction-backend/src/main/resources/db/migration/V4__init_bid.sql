-- V4__init_bid.sql
-- 出价记录表（决策 H6：UNIQUE 索引兜底防抖 + 分区表）
-- 注意：MySQL 8.0 不支持在分区表上创建 FOREIGN KEY（错误 1506），
--       auction_id / user_id 的引用完整性由 service 层在写入前校验。

CREATE TABLE bid_record (
    id BIGINT NOT NULL AUTO_INCREMENT,
    auction_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    price DECIMAL(12,2) NOT NULL CHECK (price >= 0),
    debounce_key VARCHAR(64) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    -- 分区键 created_at 必须包含在主键中（MySQL 8.0 限制）
    PRIMARY KEY (id, created_at),
    -- 决策 H6 关联：防抖兜底；MySQL 8.0 还要求所有 UNIQUE 索引
    -- 都必须包含分区列，所以 created_at 也要加进 debounce 唯一键。
    -- 因此 DB 层兜底为「毫秒级精确去重」，2 秒窗去重由
    -- 业务层（BidService → Redis SETNX）保证。
    UNIQUE INDEX uk_bid_debounce (auction_id, user_id, debounce_key, created_at),
    INDEX idx_bid_auction_time (auction_id, created_at DESC),
    INDEX idx_bid_user (user_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
PARTITION BY RANGE (TO_DAYS(created_at)) (
    PARTITION p2026_q2 VALUES LESS THAN (TO_DAYS('2026-07-01')),
    PARTITION p2026_q3 VALUES LESS THAN (TO_DAYS('2026-10-01')),
    PARTITION p2026_q4 VALUES LESS THAN (TO_DAYS('2027-01-01')),
    PARTITION p_future VALUES LESS THAN MAXVALUE
);
