-- V3__init_auction.sql
-- 拍卖商品表（决策 2：end_time 不可变 + actual_end_time 一次性写入）

CREATE TABLE auction (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    seller_id BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL,
    cover_url VARCHAR(500),
    description TEXT,
    live_stream_url VARCHAR(500),
    status ENUM('PENDING', 'ACTIVE', 'ENDED', 'UNSOLD', 'CANCELLED') NOT NULL DEFAULT 'PENDING',
    start_time DATETIME(3) NOT NULL,
    end_time DATETIME(3) NOT NULL,
    actual_end_time DATETIME(3) NULL,
    relist_count INT NOT NULL DEFAULT 0,
    current_end_time_ms BIGINT NULL,
    created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    FOREIGN KEY (seller_id) REFERENCES user(id),
    INDEX idx_auction_status_time (status, start_time, end_time),
    INDEX idx_auction_seller (seller_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 竞拍规则表（注意 `increment` 是 MySQL 保留字，必须加反引号；
--                  MySQL 8.0 不允许列级 CHECK 引用其他列，所以跨列约束
--                  `max_price > start_price` 必须用表级 CHECK 表达）
CREATE TABLE auction_rule (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    auction_id BIGINT UNIQUE NOT NULL,
    start_price DECIMAL(12,2) NOT NULL DEFAULT 0 CHECK (start_price >= 0),
    `increment` DECIMAL(12,2) NOT NULL CHECK (`increment` > 0 AND `increment` <= 10000),
    max_price DECIMAL(12,2) NULL,
    auto_extend BOOLEAN NOT NULL DEFAULT TRUE,
    extend_seconds INT NOT NULL DEFAULT 30,
    duration_seconds INT NOT NULL DEFAULT 300 CHECK (duration_seconds > 0 AND duration_seconds <= 86400),
    pay_timeout_seconds INT NOT NULL DEFAULT 1800 CHECK (pay_timeout_seconds >= 60),
    FOREIGN KEY (auction_id) REFERENCES auction(id),
    CONSTRAINT chk_auction_rule_max_price CHECK (max_price IS NULL OR max_price > start_price)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
