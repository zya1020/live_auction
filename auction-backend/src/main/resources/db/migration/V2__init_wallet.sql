-- V2__init_wallet.sql
-- 钱包表（决策 7：version 字段用于 CAS 乐观锁）

CREATE TABLE wallet (
    user_id BIGINT PRIMARY KEY,
    balance DECIMAL(12,2) NOT NULL DEFAULT 0 CHECK (balance >= 0),
    frozen_balance DECIMAL(12,2) NOT NULL DEFAULT 0 CHECK (frozen_balance >= 0),
    version INT NOT NULL DEFAULT 0,
    updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    FOREIGN KEY (user_id) REFERENCES user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE wallet_transaction (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    type ENUM('BID_FREEZE', 'BID_UNFREEZE', 'PAY_DEDUCT', 'PAY_REFUND', 'CANCEL_UNFREEZE') NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    ref_bid_id BIGINT NULL,
    ref_order_id BIGINT NULL,
    created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (user_id) REFERENCES user(id),
    INDEX idx_wtx_user_time (user_id, created_at DESC),
    INDEX idx_wtx_bid (ref_bid_id),
    INDEX idx_wtx_order (ref_order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
