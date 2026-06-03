-- V6__init_bid_record_archive.sql
-- 冷表：bid_record 归档目标表（设计文档 §12.2 / 决策 9）。
-- 用 LIKE 复制结构（含所有索引），再 REMOVE PARTITIONING 移除分区——
-- 冷表不需要按时间分区，归档数据按月批量移入，查询极少（审计 / 合规）。
--
-- 注意：MySQL 8.0 不允许在 UNIQUE 索引外单独对归档表加 FK（保持与 bid_record
-- 同样的 service 层校验约定）；auction_id / user_id 无 FK。

CREATE TABLE bid_record_archive LIKE bid_record;
ALTER TABLE bid_record_archive REMOVE PARTITIONING;
