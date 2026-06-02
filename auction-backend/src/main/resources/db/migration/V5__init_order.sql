-- V5__init_order.sql
-- 订单表（注意 MySQL 保留字 "order"，表名用 order_tbl；决策 H6：UNIQUE 防重复建单）

CREATE TABLE order_tbl (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    auction_id BIGINT NOT NULL,
    buyer_id BIGINT NOT NULL,
    final_price DECIMAL(12,2) NOT NULL,
    status ENUM('PENDING', 'PAID', 'CLOSED', 'REFUNDED', 'TIMEOUT') NOT NULL DEFAULT 'PENDING',
    paid_amount DECIMAL(12,2) NULL,
    payment_method ENUM('MOCK', 'WECHAT', 'ALIPAY') NOT NULL DEFAULT 'MOCK',
    transaction_id VARCHAR(64) NULL,
    paid_at DATETIME(3) NULL,
    created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    FOREIGN KEY (auction_id) REFERENCES auction(id),
    FOREIGN KEY (buyer_id) REFERENCES user(id),
    UNIQUE INDEX uk_order_auction (auction_id),
    INDEX idx_order_buyer (buyer_id, created_at DESC),
    INDEX idx_order_status (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
