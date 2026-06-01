# 任务分解

> 任务编号规则：`T<phase>.<group>.<seq>`。阶段 1 是本 change 的可交付物；阶段 2+ 是后续 change。

---

## 阶段 1：修订设计文档（本 change 的范围）

### 1.1 修复一档硬伤

- [ ] **T1.1.1 修 `bid_record` 的防抖去重精度**
  - 位置：`2026-05-31-live-auction-design.md:99-105, :138`
  - 操作：`created_at DATETIME` → `DATETIME(3)`；同步更新 2.2 索引说明文档
  - 验收：唯一索引在 1 秒内多次 bid 时行为可预测（要么全部允许，要么第二次 40001 而非 50001）

- [ ] **T1.1.2 给 `order` 表加唯一约束 + 状态 CAS 描述**
  - 位置：`:111-120`
  - 操作：补 `UNIQUE INDEX uk_order_auction(auction_id)`；新增段落说明"建单并发安全：DB 唯一约束 + 状态 CAS"
  - 验收：状态机 5.3 节里 `END → CREATE_ORDER` 的转换明确标注"唯一约束兜底 + 状态字段 CAS"

- [ ] **T1.1.3 WS 鉴权：userId 从 STOMP CONNECT 解析**
  - 位置：`:303-308, 4.4`
  - 操作：删除消息体里的 `userId`；新增 4.6 节"WS 鉴权契约"，说明 JWT 放在 STOMP CONNECT 头、`HandshakeInterceptor` 解析、`ChannelInterceptor` 注入 session
  - 验收：BID 消息 schema 不含 `userId`；4.6 节给出可实施的鉴权链

- [ ] **T1.1.4 反狙杀移到 BID 处理内**
  - 位置：`:476-478, 6.1`
  - 操作：6.1 流程改为"防抖 → 状态检查 → 锁 → 价格校验 → 写记录 → **同步延时检查** → 释放锁"；6.2 降级为"兜底：每 1 秒扫描所有 ACTIVE 拍卖，endTime < now+10s 且无人出价则强制结束"
  - 验收：6.1 流程图与代码实现可一一对应；6.2 明确"是兜底不是主路径"

- [ ] **T1.1.5 倒计时精度：服务器发 endTimeMs，客户端本地计算**
  - 位置：`:374-383`
  - 操作：把 TIMER 消息的 `remainSeconds` 改为 `endTimeMs`（毫秒时间戳）+ `serverNowMs`（对时用）；新增段落"客户端用 `performance.now()` / `requestAnimationFrame` 倒计"
  - 验收：满足课题"毫秒级同步"硬指标；TIMER 消息频率从 5 秒改为 30~60 秒（仅对时）

### 1.2 重构状态机

- [ ] **T1.2.1 把订单生命周期剥出竞拍状态机**
  - 位置：`:393-441`
  - 操作：5.1 节只保留 5 个竞拍状态（`PENDING / ACTIVE / ENDED / UNSOLD / CANCELLED`），删除 `PAUSED / ORDERED / CLOSED`；新增 5.5 节"OrderStateMachine"：`PENDING → PAID → CLOSED / TIMEOUT`
  - **联动决策 D2**：`TIMEOUT` 后订单 `→ CANCELLED`，竞拍 `→ PENDING` 重拍，**重置出价历史**（Redis 清空 `current_price` / `ranking`，DB 保留 `bid_record` 审计），推送 `RE_LISTED` WS 事件
  - 验收：竞拍状态机里不出现"PAY"事件；订单状态机独立成段；TIMEOUT → PENDING 重拍有完整流程图

- [ ] **T1.2.2 补 `CANCELLED` WS 事件**
  - 位置：4.4
  - 操作：新增 `CANCELLED` 消息类型 + 字段（`reason`, `refundStatus`）
  - 验收：所有 `→ CANCELLED` 的转换在 4.4 都有对应事件

- [ ] **T1.2.3 补 `HIT_MAX` 事件**
  - 位置：5.3, 5.4
  - 操作：新增事件 `HIT_MAX`，转换 `ACTIVE + HIT_MAX → ENDED`（同步建单）；5.4 补一句"封顶价立即成交 = HIT_MAX"
  - 验收：状态机里 5.4 的"封顶价"条款能映射到具体转换

- [ ] **T1.2.4 显式 endTime 真源**
  - 位置：5.x, 6.1
  - 操作：新增段落"endTime 单一真源"：可变 endTime 在 Redis（`auction:{id}:end_time`），DB endTime 不可变（仅审计用），所有写路径从 Redis 读
  - 验收：6.1 流程图里的"延时检查"明确从 Redis 读 endTime

- [ ] **T1.2.5 删除 PAUSED 状态**
  - 位置：`:402, :437-438`
  - 操作：删除 `PAUSED` 状态、`PAUSE` / `RESUME` 事件；如确需保留需补"剩余时长计算规则"
  - 验收：v1 状态机不出现 PAUSED

### 1.3 补三档功能缺口

- [ ] **T1.3.1 加 `user.role` 字段**
  - 位置：`:53-60`
  - 操作：`role ENUM('HOST','BIDDER','ADMIN') NOT NULL DEFAULT 'BIDDER'`；新增段落"主播端鉴权"（`/api/admin/*` 需校验 `role=HOST` 且 `seller_id=auction.seller_id`）
  - 验收：状态机、API 文档里所有"主播"操作都有归属校验

- [ ] **T1.3.2 加 `auction.live_stream_url`**
  - 位置：`:64-77`
  - 操作：加列 `VARCHAR(500)` 存 mp4 URL 字符串（**决策 D4**）；前端章节 4 补一句"用 `<video src autoplay loop muted />` 循环播放"
  - 验收：`auction` 表能存视频源；前端 demo 视频能循环播放

- [ ] **T1.3.3 加 `OUTBID` / `LEADING` 定向事件**
  - 位置：4.4
  - 操作：二选一：
    - 方案 A：新增 `OUTBID`（定向推给前一名）+ `LEADING`（定向推给新第一名）
    - 方案 B：在 BID 广播消息里加 `previousLeaderId` 字段，客户端 O(1) 判断
  - 验收：方案选择记录在 `design.md`；4.4 给出选型后的消息 schema

- [ ] **T1.3.4 错误码字典**
  - 位置：3.x
  - 操作：新增 3.5 节"Error Code Dictionary"，分 5 段（0 / 1xxx / 4xxx / 41xxx / 5xxx / 429）；至少列 20 个常见错误码
  - 验收：客户端 / 服务端 / 测试用例能引用唯一错误码

- [ ] **T1.3.5 用户在线判定**
  - 位置：`:155, 6.x`
  - 操作：`SADD` → `ZADD`（分数 = 心跳 ms）；新增定期清理任务（每 30 秒 `ZREMRANGEBYSCORE`）
  - 验收：6.x 给出"用户上下线 / 心跳超时清理"完整流程

- [ ] **T1.3.6 钱包 / 余额模型**
  - 位置：2.x
  - 操作：**决策 D1 = 模拟钱包扣减**
    - 新增 `wallet` 表（`user_id, balance, frozen_balance, version`）
    - 新增 `wallet_transaction` 表（`user_id, type, amount, ref_bid_id, ref_order_id, created_at`，type ∈ {`BID_FREEZE` / `BID_UNFREEZE` / `PAY_DEDUCT` / `PAY_REFUND`}）
    - 出价时**冻结**（`frozen_balance += price`），超越时**解冻**，成交付款时**扣减**
    - 文档开头加声明：「本期为模拟竞拍，资金流为数据库模拟，不涉及真实支付」
  - 验收：wallet 表 + 事务能完整跑通冻结/解冻/扣减；并发安全用乐观锁 version

- [ ] **T1.3.7 模拟支付契约**
  - 位置：3.4
  - 操作：`order` 表加 `paid_amount` / `payment_method` / `transaction_id` / `paid_at`；明确 `/api/order/{id}/pay` 行为（立即成功 / 延迟 N 秒 / 二次确认）
  - 验收：能在前端 demo 里完整走通"竞拍 → 成交 → 模拟支付 → 订单完成"

- [ ] **T1.3.8 出价幅度业务约束**
  - 位置：`:81-93`
  - 操作：`increment` 加 `CHECK (increment > 0 AND increment <= 10000)`；服务端再加运行时校验（防 DB 约束被绕过）
  - 验收：主播端配置非法值会被拒绝

### 1.4 补四档架构细节

- [ ] **T1.4.1 同步广播 vs MQ 异步的取舍**
  - 位置：`:494, 6.4`
  - 操作：6.4 改写为"WS 推送走同步路径；MQ 只承接非实时任务（审计、push 通知、可能的金额结算）"
  - 验收：架构图与"毫秒级同步"硬指标一致

- [ ] **T1.4.2 STOMP 集群路由** 🔴 **必修（决策 D5：v1 部署 2 节点）**
  - 位置：6.4
  - 操作：6.4 补一段"多 ws-gateway 节点时的房间广播"：
    - Redis Pub/Sub channel 命名：`ws:auction:{auctionId}:events`
    - 发送方：`redisTemplate.convertAndSend(...)`
    - 接收方：`RedisMessageListenerContainer` + `MessageListenerAdapter` → `SimpMessagingTemplate.convertAndSend("/topic/auction/{id}", payload)`
    - 一致性：本节点先发 Pub/Sub 再发 STOMP（避免双发）
  - 验收：实施阶段不再为"广播怎么跨节点"卡壳；2 节点 demo 互通

- [ ] **T1.4.3 限流算法选型**
  - 位置：6.4
  - 操作：选 Redisson `RRateLimiter`（令牌桶）；per-auction（每秒 N 个 bid）+ per-user（每 2 秒 1 个 bid，叠加 1.3 的防抖）
  - 验收：超过限流时返回 `429` + `Retry-After` 头

- [ ] **T1.4.4 endTime 写热点**
  - 位置：2.x, 6.x
  - 操作：在 2.1 注明 `auction.end_time`（DB）不可变；新增 Redis key `auction:{id}:end_time` 作为可变值
  - 验收：与 T1.2.4 联动一致

- [ ] **T1.4.5 拆表理由**
  - 位置：`:81-93`
  - 操作：在 `auction_rule` 表旁加一句注释"为未来规则版本化留余地，v1 阶段可考虑合表"
  - 验收：评审人能理解拆表的权衡

- [ ] **T1.4.6 `status` 字段改 ENUM**
  - 位置：`:71, :115`
  - 操作：`status VARCHAR(20)` → `ENUM(...)`（按修订后的状态机枚举）
  - 验收：DB 层防乱写

- [ ] **T1.4.7 超时未付款兜底**
  - 位置：6.3
  - 操作：明确"超时未付款 → 流拍回 PENDING，重置出价历史"或"二价递补"（决策点见 Open Question 2）
  - 验收：6.3 异常处理表有完整兜底

- [ ] **T1.4.8 日志 / 可观测性**
  - 位置：新增 9.x 节
  - 操作：定义：
    - 结构化日志字段（`traceId`, `auctionId`, `userId`, `event`, `latencyMs`, `result`）
    - 关键指标（`bid.qps`, `bid.reject_rate`, `ws.connections`, `endTime.extend_count`）
    - traceId 透传规则（HTTP 头 / STOMP CONNECT 头）
  - 验收：实施阶段不会"等到出问题了再补日志"

- [ ] **T1.4.9 数据保留策略**
  - 位置：2.4
  - 操作：在分区基础上补一句"超过 6 个月的 bid_record 归档到冷库，保留可查询"或具体策略
  - 验收：6 个月后表不会失控

### 1.5 设计决策沉淀

- [ ] **T1.5.1 写 `design.md`**
  - 把 11 个关键设计决策（6 个技术 + 5 个业务/部署）的选择 + 理由写到本 change 的 `design.md`：
    1. 订单生命周期独立状态机
    2. endTime 单一真源（Redis 可变 / DB 不可变）
    3. 反狙杀在 BID 处理内同步触发
    4. WS userId 从 STOMP CONNECT 解析
    5. 倒计时本地计算 + 周期性对时
    6. OUTBID / LEADING 选 B 方案（广播消息带 `previousLeaderId`）
    7. 模拟钱包扣减（D1）
    8. 流拍 / 超时未付款 → 回到 PENDING 重拍（D2）
    9. 延时固定 30 秒（D3）
    10. 直播源用固定 mp4 循环（D4）
    11. v1 部署 2 节点（D5）
  - 验收：未来人看 `design.md` 能理解每个权衡

### 1.6 修订对照表

- [ ] **T1.6.1 输出"原文 → 修订后"对照表**
  - 在本文件末尾追加一节 `## 修订对照表`，格式：
    ```
    | # | 原文位置 | 原文片段 | 修订后 | 理由 |
    ```
  - 验收：每条一档 ~ 三档缺口都有对应行

- [ ] **T1.6.2 输出「决策锁定一览」表**
  - 在本文件末尾追加一节 `## Decisions Locked Reference`：
    - 列出 D1-D5 五个决策的"选择 / 影响 / 对应任务编号"
    - 给后续 reviewer 一眼能看到"哪些是已拍板、哪些还在 Open"
  - 验收：每个 D 编号都对应到具体任务 ID

---

## 阶段 2：实施修复（不在本 change，下一 change `foundation-fixes`）

> ⚠️ 这些是给下一个 change 的占位任务。**本 change 不执行**。

- [ ] **T2.1 数据库迁移**
  - `bid_record.created_at` 改 `DATETIME(3)`，加 `debounce_key` 列
  - `order` 加 `UNIQUE(auction_id)` + 支付相关字段
  - `auction` 加 `live_stream_url` (mp4 URL, D4) + `current_end_time` 字段 + `relist_count` 字段（D2 重拍计数）
  - `user` 加 `role` 字段
  - `auction_rule` 加 CHECK 约束
  - `status` 字段改 ENUM
  - **新增 `wallet` 表**（D1：user_id, balance, frozen_balance, version）
  - **新增 `wallet_transaction` 表**（D1：user_id, type, amount, ref_bid_id, ref_order_id, created_at）

- [ ] **T2.2 鉴权链**
  - STOMP `HandshakeInterceptor` 解析 JWT
  - `ChannelInterceptor` 注入 `userId` 到 session
  - 删除 BID 消息体里的 `userId`

- [ ] **T2.3 反狙杀同步化**
  - BID handler 内同步延时检查
  - 5 秒轮询降级为兜底
  - 加单元测试：T+9.5s 出价必须触发延时

- [ ] **T2.4 倒计时本地化**
  - TIMER 消息 schema 改 `endTimeMs` + `serverNowMs`
  - 前端用 rAF 倒计
  - TIMER 发送频率降到 30 秒

- [ ] **T2.5 限流**
  - Redisson `RRateLimiter` per-auction + per-user
  - 429 响应 + `Retry-After` 头
  - 前端按钮在限流时禁用

- [ ] **T2.6 定向推送**
  - 实现 `OUTBID` / `LEADING`（或选 B 方案：`previousLeaderId` 字段）

- [ ] **T2.7 状态机重构**
  - 拆 `AuctionStateMachine` 和 `OrderStateMachine`
  - 状态字段 ENUM 化

- [ ] **T2.8 取消 / 封顶事件**
  - `CANCELLED` / `HIT_MAX` WS 事件
  - 取消时的退款进度推送

- [ ] **T2.8.1 流拍重拍事件（D2）**
  - `RE_LISTED` WS 事件（在订单 `TIMEOUT` 时触发）
  - 推送"商品重拍，旧出价不再有效"提示
  - 主播端可配置最大重拍次数（`relist_count >= N` 自动 `EXPIRED`）

- [ ] **T2.9 可观测性**
  - 结构化日志（logback + JSON encoder）
  - Micrometer 指标暴露
  - traceId 透传

- [ ] **T2.10 STOMP 集群路由** 🔴 **必修（D5：v1 2 节点）**
  - Redis Pub/Sub channel：`ws:auction:{auctionId}:events`
  - `MessageListenerAdapter` 桥接
  - 2 节点联调：bidder 1 在 node A，bidder 2 在 node B，都能收到广播
  - 节点宕机切换测试

- [ ] **T2.11 模拟支付**
  - 补订单表字段（`paid_amount`, `payment_method='MOCK'`, `transaction_id`, `paid_at`）
  - `/api/order/{id}/pay` 行为：模拟支付 = 立即成功 + DB 扣减（走决策 7 的 wallet）
  - 文档明确"不接真实支付通道"

- [ ] **T2.11.1 钱包服务（D1）**
  - `WalletService.freeze(userId, amount, bidId)` —— 乐观锁扣减 `balance`，增加 `frozen_balance`
  - `WalletService.unfreeze(userId, amount, bidId)` —— 反向操作
  - `WalletService.deduct(userId, orderId)` —— 扣减 `frozen_balance`（不增 balance）
  - 余额不足时返回 `40301` 错误码
  - 出价时序：BID handler 内先 freeze、再写 bid_record（如果 freeze 失败直接返回）
  - 单元测试：并发 100 个出价只允许 1 个成功（CAS 失败回滚）

- [ ] **T2.12 用户在线**
  - `ZADD` 替代 `SADD`
  - 定期清理过期成员

---

## Decisions Locked Reference

> 2026-06-01 评审会拍板的 5 个业务/部署决策。所有后续工作以此为准。

| 决策 ID | 主题 | 选择 | 关联任务 | 影响 |
|--------|------|------|----------|------|
| **D1** | 资金模型 | 模拟钱包扣减 | T1.3.6, T2.1, T2.11.1 | 新增 `wallet` / `wallet_transaction` 表 + WalletService 冻结/解冻/扣减 |
| **D2** | 流拍后处理 | 回到 PENDING 重拍 | T1.2.1, T2.8.1 | 订单 `TIMEOUT → CANCELLED`，竞拍 `→ PENDING`，重置出价历史，推送 `RE_LISTED` |
| **D3** | 延时幅度 | 固定 30 秒 | T1.4.x | schema 保持 `extend_seconds INT DEFAULT 30`，不加 min/max |
| **D4** | 直播源 | 固定 mp4 循环 | T1.3.2, T2.1 | `live_stream_url` 存 mp4 URL；前端 `<video>` 标签 |
| **D5** | WS 集群规模 | 2 节点演示 | T1.4.2, T2.10 | 必修 Pub/Sub 桥接 + 跨节点路由 |

> **决策 1-6**（技术架构）在 `design.md` 里有完整"选择 + 备选 + 理由 + 代价"四段式。
> **决策 7-11**（业务/部署）= D1-D5，在 `design.md` 决策 7-11 节里。

---

## 阶段 3：验证（待 T2 完成后另起 change）

- [ ] **T3.1 性能压测**
  - 单直播间 1000+ 用户并发出价
  - WS 消息延迟 < 100ms（P95）

- [ ] **T3.2 竞态测试**
  - T+9.9s 出价必须触发延时
  - 两台机同时建单只能成功一条
  - 同一用户 1 秒内连点 5 次只有 1 次成功

- [ ] **T3.3 端到端 demo**
  - 主播发拍 → 用户出价 → 自动延时 → 封顶 → 成交 → 模拟支付 → 订单完成

---

## 完成定义（DoD）

### 阶段 1（本 change）
- `proposal.md` 评审通过
- `tasks.md` 阶段 1 全部勾选
- `design.md` **11 个决策**都有"选择 + 备选 + 理由 + 代价"四段式
- `2026-05-31-live-auction-design.md` 修订版落地，**每条一档 ~ 三档缺口都有对应修改**
- 修订对照表完整
- 5 个 Decisions Locked（D1-D5）已落地到相关任务

### 阶段 2（下一个 change）
- 所有 T2.x 勾选
- 单元测试覆盖率 > 70%（核心竞拍模块 > 90%）
- 压测通过 T3.1
