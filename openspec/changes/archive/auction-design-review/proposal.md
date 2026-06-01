# 直播竞拍系统设计文档评审与修订

## Why

`docs/superpowers/specs/2026-05-31-live-auction-design.md` 是当前唯一的设计输入。对照课题要求（`抖音电商AI全栈课题-直播竞拍全栈系统.md`）做评审后，发现：

- **5 个一档硬伤**会直接让系统跑起来就崩，或违背课题的硬指标（"毫秒级同步"、"绝对不允许一笔出价扣两次钱"）。
- **5 个二档逻辑漏洞**在业务流程上跑不通（状态机断链、事件未广播、竞态没收敛）。
- **8 个三档功能缺口**在课题明确要求的能力上没有落点（主播角色、模拟直播流、被超越推送、错误码字典、支付契约等）。
- **9 个四档架构/实现细节**在落地阶段会引起争议或返工（同步广播 vs MQ 异步、限流算法、endTime 写热点、日志/可观测性等）。

这些缺口如果在编码阶段才被发现，要么改 schema 要么改协议，代价远大于在设计文档里修订。本 change 的目标是在动代码前把设计文档修齐到可施工状态。

## What Changes

### 阶段 1（本 change 的可交付物）
- 修订 `docs/superpowers/specs/2026-05-31-live-auction-design.md`，把下面 4 档缺口补齐。
- 输出 `design.md`（在本 change 下），对若干关键设计决策给出选择 + 理由。
- 输出一份**修订对照表**（在 tasks.md 里），把"原文位置 → 修订后表述 → 理由"逐条对应。

### 阶段 2（不在本 change 范围，将作为后续 change `foundation-fixes` 实施）
- 按修订后的设计文档实施：schema 迁移、WS 鉴权、反狙杀、限流、可观测性等。

## 缺口清单

### 🔴 一档：会直接出 bug 或违背课题硬指标（5 条）

| # | 位置 | 缺口 | 修订方向 |
|---|------|------|----------|
| 1.1 | `2026-05-31-live-auction-design.md:99-105, :138` | `bid_record.created_at` 是秒级 DATETIME，但 `UNIQUE(auction_id, user_id, created_at)` 依赖它做防抖去重 → 1 秒内连点第二次会报 `Duplicate entry` 而不是友好提示 | 用 `DATETIME(3)` 毫秒精度，或引入独立 `debounce_key` 列 |
| 1.2 | `2026-05-31-live-auction-design.md:111-120` | `order` 表缺 `UNIQUE(auction_id)` 约束，并发的"竞拍结束"处理器可能各插一条订单 | 加 `UNIQUE INDEX uk_order_auction(auction_id)` + 状态 CAS 双重保险 |
| 1.3 | `2026-05-31-live-auction-design.md:303-308` | WS BID 消息里 `userId` 由客户端传 → 鉴权完全缺失，任何人可冒充 | `userId` 必须从 STOMP CONNECT 头的 JWT 解析、由服务端绑定到 session |
| 1.4 | `2026-05-31-live-auction-design.md:476-478` | 自动延时是"5 秒轮询 + 10 秒阈值"组合 → 有效窗口 5~15 秒，反狙杀严重退化 | 延时检查移到 BID 处理内同步触发，轮询降级为兜底 |
| 1.5 | `2026-05-31-live-auction-design.md:374-383, 课题:53` | TIMER 消息发整秒 `remainSeconds` → 无法满足课题"毫秒级同步"硬指标 | 服务器发 `endTimeMs` 绝对时间戳，客户端本地用 rAF 倒计；TIMER 降级为对时校正 |

### 🟠 二档：业务流程的逻辑漏洞（5 条）

| # | 位置 | 缺口 | 修订方向 |
|---|------|------|----------|
| 2.1 | `:434-435, :489` | 状态机里 `PAY` / `PAY_COMPLETE` 命名错位（"PAY"是用户点还是系统建单？），`ORDERED + TIMEOUT` 没有目标状态 | 把订单生命周期从竞拍状态机剥出，独立成 `OrderStateMachine`：`PENDING → PAID → CLOSED / TIMEOUT`；**`TIMEOUT` 后回到竞拍 `PENDING` 重拍**（见决策 D2） |
| 2.2 | `:425-441, 4.4 节` | `ACTIVE + CANCEL → CANCELLED` 存在，但 WS 消息类型里没有 `CANCELLED` 事件 → 已出价用户收不到取消通知 | 在 4.4 补 `CANCELLED` 事件 + 退款进度 |
| 2.3 | `:452, 5.3 转换表` | 封顶价触发的成交路径在状态机里缺失（`HIT_MAX` 事件不存在） | 新增事件 `HIT_MAX`：`ACTIVE + HIT_MAX → ENDED` 并同步建单 |
| 2.4 | 全文 | "最后毫秒出价"的竞态：服务端时钟 / Redis endTime / DB endTime 是三个来源，没指定真源 | 显式定义：可变 endTime 在 Redis（唯一真源），DB endTime 保持原始计划不变 |
| 2.5 | `:402, :437-438` | `PAUSED` 状态是范围蔓延，课题没要求 | v1 砍掉；如需保留需补"暂停时剩余时长怎么算"的规则 |

### 🟡 三档：和课题要求对不上的功能缺口（8 条）

| # | 位置 | 缺口 | 修订方向 |
|---|------|------|----------|
| 3.1 | `user` 表 | 缺"主播"角色字段。课题明确分"商家/主播端"和"用户端" | 加 `role ENUM('HOST','BIDDER','ADMIN')`，并补 `/api/admin/*` 的归属校验 |
| 3.2 | `auction` 表 | 缺 `live_stream_url`，课题要求"模拟直播画面" | 加列存 mp4 URL 字符串（见决策 D4）；前端 `<video>` 标签循环播放 |
| 3.3 | 4.4 WS 消息 | 缺 `OUTBID` / `LEADING` 定向推送，课题要求"接收「被超越」"、"🎉 领先！" | 加 `OUTBID` 定向事件 + `LEADING` 定向事件；或在广播 BID 消息里带 `previousLeaderId` |
| 3.4 | 全文 | 错误码字典缺失，只示例了 40001 | 引入分层错误码：1xxx 通用客户端、4xxx 业务规则、41xxx 鉴权、429 限流、5xxx 服务端 |
| 3.5 | `:155, 全文` | 缺"用户在线"判定逻辑，`SADD` 不带 TTL → 掉线 / 断电的用户不会清出 | 用 `ZADD` 存心跳时间 + 定期清理过期成员 |
| 3.6 | 全文 | 缺钱包 / 余额模型。课题"绝对不允许一笔出价扣两次钱"暗示真金白银 | **决策 D1：模拟钱包扣减**——新增 `wallet` / `wallet_transaction` 表 + 冻结/扣减/解冻事务；不动真实支付 |
| 3.7 | `/api/order/{id}/pay`, `order` 表 | 缺模拟支付的契约：order 表没 `paid_amount` / `payment_method` / `transaction_id` | 补支付字段 + 明确"模拟支付"的语义（立即成功 / 延迟模拟 / 二次确认） |
| 3.8 | `auction_rule` | 缺出价幅度的业务约束（`increment` 允许 0 或负数？） | 加 CHECK 约束 + 服务端校验 + 合理上下限（建议 0.01 ~ 10000） |

### 🔵 四档：架构 / 实现的细节疑问（9 条）

| # | 位置 | 缺口 | 修订方向 |
|---|------|------|----------|
| 4.1 | `:494` | "出价成功 → 写 MQ → 异步广播" 给"毫秒级同步"打了折扣 | WS 推送走同步路径（出价处理线程内直接 `convertAndSend`），MQ 只承接非实时任务 |
| 4.2 | 全文 | STOMP 集群间的房间广播没画：2 个 ws-gateway 实例如何跨节点路由 | **决策 D5：v1 必修 2 节点**——显式 Redis Pub/Sub channel 命名（如 `ws:auction:{id}:events`）+ `MessageHandler` 桥接方式 |
| 4.3 | `:496` | 限流被声明但没指定算法 | 选型：令牌桶（Redisson `RRateLimiter`），per-auction + per-user 双层 |
| 4.4 | DB Schema | `auction.end_time` 在 DB 里被频繁 UPDATE（自动延时 +30s）→ 行锁竞争 + 主从延迟 | 可变 endTime 放 Redis；DB endTime 保持"原始计划结束时间"不可变 |
| 4.5 | `auction` + `auction_rule` | 1:1 关系没解释拆表理由 | 要么合表；要么补一句"为未来规则版本化留余地" |
| 4.6 | `auction.status`, `order.status` | 字段类型松（VARCHAR），DB 层不防乱写 | 改 `ENUM(...)` |
| 4.7 | 全文 | 缺超时未付款的兜底规则（二价递补 / 直接流拍 / 重新上架） | 产品决策：建议"流拍回 PENDING，重置出价历史" |
| 4.8 | 全文 | 缺日志 / metrics / tracing 设计，1000 QPS 系统生产排障无据 | 至少定义：哪些事件结构化日志、哪些指标要采、traceId 透传 |
| 4.9 | 全文 | 缺数据保留策略，`bid_record` 永远增长 | 在分区基础上定归档/冷热分离规则 |

## Impact

- **可读性**: 评审后的设计文档将多 ~30% 篇幅，但每段都对应到一条课题要求。
- **可实施性**: 实施阶段的争议（同步 vs 异步广播、endTime 真源、限流算法）会显著减少。
- **范围**: 本 change **不**写代码；只改设计文档 + 沉淀设计决策到 `design.md`。
- **后续 change**: `foundation-fixes`（待创建）按本设计实施。

## Non-Goals

- 不实现任何代码（那是 `foundation-fixes` change 的事）。
- 不重写整个设计文档（结构不动，只在原文基础上修订 + 增补）。
- 不引入新的中间件（Redis / MySQL / RocketMQ 保持）。
- 不变更技术栈（Java Spring Boot 保持）。
- 不为 v2 特性铺路（二价拍卖、出价代理 bot、AI 客服等都排除）。

## Decisions Locked（2026-06-01 评审会拍板）

| # | 决策点 | 选择 | 影响 |
|---|--------|------|------|
| D1 | 资金模型 | **模拟钱包扣减** | 新增 `wallet` / `wallet_transaction` 表 + 冻结/扣减/解冻事务；不动真实支付。详细见 `design.md` 决策 7。 |
| D2 | 流拍后处理 | **回到 PENDING 重拍** | `ORDERED + TIMEOUT → CANCELLED`，商品回到 `PENDING`，**重置出价历史**重新开拍。详细见 `design.md` 决策 8。 |
| D3 | 延时幅度 | **固定 30 秒** | 保持 `extend_seconds INT DEFAULT 30`；不加 min/max 列。详细见 `design.md` 决策 9。 |
| D4 | 直播源 | **固定 mp4 循环** | `auction.live_stream_url` 存 mp4 URL 字符串；前端 `<video>` 标签循环播放。详细见 `design.md` 决策 10。 |
| D5 | WS 集群规模 | **2 节点演示** | 必修 4.2：Redis Pub/Sub 桥接 + `MessageHandler` 跨节点路由。详细见 `design.md` 决策 11。 |

## 关联

- 原始设计文档：`docs/superpowers/specs/2026-05-31-live-auction-design.md`
- 课题描述：`抖音电商AI全栈课题-直播竞拍全栈系统.md`
- 详细任务分解：`tasks.md`
- 关键设计决策：`design.md`
