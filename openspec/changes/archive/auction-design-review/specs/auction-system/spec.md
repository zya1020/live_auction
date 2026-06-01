# auction-system

## Purpose

为抖音直播场景提供高并发实时竞拍系统。本规格定义 v1 能力边界：多直播间隔离、自动延时反狙杀、模拟钱包扣减、毫秒级倒计时、2 节点 WebSocket 集群、跨节点房间广播。

设计依据：`docs/superpowers/specs/2026-05-31-live-auction-design.md`（待修订）。
决策依据：`openspec/changes/auction-design-review/design.md`（决策 1-11）。
待办依据：`openspec/changes/auction-design-review/tasks.md`。

---

## ADDED Requirements

### Requirement: 模拟钱包扣减
系统 MUST 提供模拟钱包模型，分可用余额（`balance`）和冻结余额（`frozen_balance`）两种状态。所有资金变动走冻结/解冻/扣减三段式，**MUST NOT** 接真实支付通道。

#### Scenario: 出价冻结可用余额
- **WHEN** 用户出价 100 元，wallet.balance=500, frozen_balance=0
- **THEN** balance 变为 400，frozen_balance 变为 100
- **AND** wallet.version 自增 1
- **AND** 关联的 bid_record 写入成功

#### Scenario: 余额不足拒绝出价
- **WHEN** 用户出价 600 元，wallet.balance=500
- **THEN** 返回错误码 40301
- **AND** 不创建 bid_record
- **AND** wallet 状态不变

#### Scenario: 被超越自动解冻
- **WHEN** 用户的出价被新的更高出价超越
- **THEN** frozen_balance 减少对应金额，balance 恢复
- **AND** 写入 type=`BID_UNFREEZE` 的 wallet_transaction

#### Scenario: 并发 CAS 失败回滚
- **WHEN** 同一用户并发 100 个出价请求，每个 100 元，balance=100
- **THEN** 最多 1 个请求成功，其余 99 个因 wallet.version 不匹配被回滚
- **AND** wallet 余额保持一致（不出现重复扣减）

#### Scenario: 文档显式声明非真实支付
- **GIVEN** 任何时候查阅 `2026-05-31-live-auction-design.md`
- **THEN** 文档开头包含「本期为模拟竞拍，资金流为数据库模拟，不涉及真实支付」声明

---

### Requirement: 出价价格校验
出价请求的价格 MUST 严格大于当前最高价，否则 MUST 返回业务错误码 40001。

#### Scenario: 正常加价
- **WHEN** 当前价 150 元，用户出价 160 元
- **THEN** 出价成功，房间广播 BID 事件
- **AND** Redis `auction:{id}:current_price` 更新为 160

#### Scenario: 价格过低
- **WHEN** 当前价 150 元，用户出价 150 元
- **THEN** 返回错误码 40001
- **AND** 响应 data 包含 `minBidPrice: 160` 提示用户

#### Scenario: 价格校验在锁内执行
- **WHEN** 并发两个出价，价格都是 160
- **THEN** 只有第一个获得分布式锁的请求成功
- **AND** 第二个请求在锁内重新读 current_price，发现已被更新，返回 40001

---

### Requirement: 出价防抖
同一用户在同一拍卖 2 秒内 MUST 只能成功出价一次。防抖基于 Redis 防抖键 + DB 唯一约束双重保险。

#### Scenario: 2 秒内重复出价
- **WHEN** 用户在 1.5 秒内连续点击出价两次
- **THEN** 第一次成功，第二次返回 40002 错误码
- **AND** 防抖键 `bid:{userId}:{auctionId}:last` TTL=2 秒

#### Scenario: 防抖键过期后允许
- **WHEN** 上次出价 2.5 秒后再次出价
- **THEN** 防抖键已过期，第二次出价被允许

#### Scenario: DB 唯一索引兜底
- **WHEN** bid_record 表 `UNIQUE(auction_id, user_id, debounce_key)` 约束触发
- **THEN** INSERT 失败，但被应用层捕获并转换为友好错误码 40002
- **AND** 不抛 500 错误

#### Scenario: 毫秒精度时间戳
- **WHEN** 数据库 bid_record.created_at 列
- **THEN** 类型为 DATETIME(3)，精度到毫秒
- **AND** debounce_key 列为 `MD5(auction_id+user_id+floor(now_ms/2000))`

---

### Requirement: 自动延时同步触发
当剩余时间小于 10 秒时，新出价 MUST **在 BID handler 内同步触发** 30 秒延时，**MUST NOT** 仅依赖定时轮询。

#### Scenario: 触发延时
- **WHEN** 当前 endTime = now + 8 秒，用户出价成功
- **THEN** 新的 Redis endTime = oldEndTime + 30 秒
- **AND** 立即广播 EXTEND 事件给房间所有人
- **AND** 延时判断在 BID handler 同步执行

#### Scenario: 剩余时间充足不延时
- **WHEN** 当前 endTime = now + 60 秒
- **THEN** 出价不触发延时，endTime 不变

#### Scenario: 轮询兜底异常
- **WHEN** BID handler 异常但 auction.status 仍为 ACTIVE
- **THEN** 5 秒轮询任务扫描到 endTime < now + 10 秒且 lastBidTime < now - 5 秒
- **AND** 兜底任务强制结束拍卖为 ENDED

#### Scenario: 延时幅度固定 30 秒
- **WHEN** 出价触发延时
- **THEN** 延时时长严格等于 auction_rule.extend_seconds（默认 30 秒）
- **AND** 不做随机化

---

### Requirement: 竞拍状态机
竞拍 MUST 包含 5 个状态：`PENDING` / `ACTIVE` / `ENDED` / `UNSOLD` / `CANCELLED`。状态机驱动所有竞拍生命周期。

#### Scenario: 正常开拍
- **WHEN** auction.start_time 到达
- **THEN** 状态从 PENDING 转换为 ACTIVE
- **AND** 广播 START 事件

#### Scenario: 正常结束有成交
- **WHEN** auction.end_time 到达且 bid_record 存在
- **THEN** 状态从 ACTIVE 转换为 ENDED
- **AND** 自动为最高出价者建单（最高出价者 = `ZREVRANGE auction:{id}:ranking 0 0`）

#### Scenario: 流拍
- **WHEN** auction.end_time 到达但无 bid_record
- **THEN** 状态从 ACTIVE 转换为 UNSOLD

#### Scenario: 主播取消
- **WHEN** auction.status = ACTIVE，主播调用取消端点
- **THEN** 状态转换为 CANCELLED
- **AND** 广播 CANCELLED 事件（包含 reason 和 refundStatus 字段）
- **AND** wallet 冻结金额被解冻

#### Scenario: 封顶成交
- **WHEN** 出价价格达到 auction_rule.max_price
- **THEN** 触发 HIT_MAX 事件
- **AND** 状态立即从 ACTIVE 转换为 ENDED
- **AND** 自动为出价者建单

#### Scenario: 不存在 PAUSED 状态
- **WHEN** 任何代码尝试转换到 PAUSED
- **THEN** DB ENUM 约束拒绝写入
- **AND** 应用层不暴露 PAUSE/RESUME 端点

---

### Requirement: 订单状态机独立
订单 MUST 有自己的状态机：`PENDING` → `PAID` → `CLOSED / TIMEOUT`。订单状态机 MUST 与竞拍状态机解耦，通过事件总线通信。

#### Scenario: 模拟支付成功
- **WHEN** 用户在 PENDING 订单上调用 `/api/order/{id}/pay`
- **THEN** 订单从 PENDING 转换为 PAID，然后 CLOSED
- **AND** wallet.frozen_balance 减少，balance 不变
- **AND** 写入 type=`PAY_DEDUCT` 的 wallet_transaction

#### Scenario: 超时未付款
- **WHEN** 订单 PENDING 状态超过 N 分钟（默认 30 分钟）未付款
- **THEN** 订单从 PENDING 转换为 TIMEOUT
- **AND** 发布 AuctionReListEvent
- **AND** auction.status 从 ENDED 回到 PENDING
- **AND** Redis `auction:{id}:current_price` 和 `ranking` 被清空
- **AND** DB bid_record 保留（审计用）
- **AND** 广播 RE_LISTED 事件给房间
- **AND** wallet 冻结金额被解冻

#### Scenario: 状态机边界
- **GIVEN** 任何代码尝试在订单上做非法状态转换
- **THEN** OrderStateMachine 拒绝并抛业务异常
- **AND** 不直接 UPDATE order.status

---

### Requirement: 订单唯一性
每个 auction MUST 只能生成一个 order 记录。系统 MUST 用 DB 唯一约束 + 状态 CAS 双重保险。

#### Scenario: 防止重复建单
- **WHEN** 两个并发的"竞拍结束"处理器尝试为同一 auction 建单
- **THEN** 第一个 INSERT 成功
- **AND** 第二个因 `UNIQUE INDEX uk_order_auction(auction_id)` 失败
- **AND** 失败方不抛 500，而是查询已存在的 order_id 复用

#### Scenario: 状态 CAS 配合
- **WHEN** 应用层在状态转换前 `SELECT order.auction_id WHERE status = 'PENDING'`
- **THEN** 通过乐观锁 + DB 唯一约束双重保证最终一致性

---

### Requirement: 毫秒级倒计时
倒计时精度 MUST 达到毫秒级。倒计时 MUST 由客户端本地计算，服务器 MUST 周期性对时校正。

#### Scenario: 客户端本地倒计
- **WHEN** 客户端首次收到 TIMER 消息携带 `endTimeMs`
- **THEN** 客户端用 `requestAnimationFrame` 本地倒计
- **AND** 显示精度 16ms（60fps）

#### Scenario: 服务器下发绝对时间戳
- **WHEN** 服务器发送 TIMER 消息
- **THEN** 消息体包含 `endTimeMs`（绝对毫秒时间戳）和 `serverNowMs`（服务器当前毫秒时间戳）
- **AND** 不再使用 `remainSeconds` 整数字段

#### Scenario: TIMER 周期性对时
- **WHEN** 服务器每 30-60 秒发送一次 TIMER 消息
- **THEN** 客户端用 `serverNowMs - performance.now()` 重新计算 `offset`
- **AND** 修正常见的本地时钟漂移

#### Scenario: 移动端后台切回前台
- **WHEN** 用户切回浏览器前台，`document.visibilityState` 变为 `visible`
- **THEN** 客户端触发 `visibilitychange` 监听器
- **AND** 立即拉取最新 `endTimeMs` 重新对齐

---

### Requirement: WebSocket 鉴权
WebSocket userId MUST 从 STOMP CONNECT 头的 JWT 解析，**MUST NOT** 由消息体传。JWT MUST 由 HandshakeInterceptor 解析，userId 注入到 session attributes。

#### Scenario: 合法 JWT
- **WHEN** 客户端 STOMP CONNECT 头携带 `Authorization: Bearer <JWT>`
- **THEN** HandshakeInterceptor 解析 JWT
- **AND** userId 注入到 StompHeaderAccessor 的 session attributes
- **AND** 该 session 的所有出价 userId 由 session 提供

#### Scenario: 非法/缺失 JWT
- **WHEN** 客户端 STOMP CONNECT 头缺失或 JWT 过期
- **THEN** 握手失败
- **AND** 返回错误码 41001
- **AND** 不创建 session

#### Scenario: BID 消息不含 userId
- **WHEN** 客户端发送 BID 消息
- **THEN** 服务端用 session 里的 userId 覆盖消息体里的 userId 字段
- **AND** 客户端伪造的 userId 被忽略
- **AND** BID 消息 schema 不包含 userId 字段

#### Scenario: ChannelInterceptor 注入
- **WHEN** ChannelInterceptor.preSend 阶段
- **THEN** 注入 userId 到 Principal
- **AND** Controller 可以通过 @AuthenticationPrincipal 拿到

---

### Requirement: 房间级 WebSocket 集群
v1 MUST 部署 2 个 ws-gateway 节点，房间级广播 MUST 通过 Redis Pub/Sub 跨节点路由。

#### Scenario: 跨节点广播
- **WHEN** bidder 1 在 node A 出价，bidder 2 在 node B
- **THEN** node A 的 BID handler 发送 `ws:auction:{id}:events` 到 Redis Pub/Sub
- **AND** node A 和 node B 的 MessageListenerAdapter 都收到消息
- **AND** bidder 1 和 bidder 2 都看到 BID 广播

#### Scenario: 一致性避免双发
- **WHEN** node A 发送广播
- **THEN** node A 先发 Pub/Sub，再回本节点的 STOMP 客户端
- **AND** 本节点只收到一次（不双发）

#### Scenario: Pub/Sub channel 命名
- **GIVEN** 任何频道定义
- **THEN** 频道名严格遵循 `ws:auction:{auctionId}:events` 格式

---

### Requirement: 定向推送（前一名被超越）
被超越者 MUST 能从 BID 广播中识别自己被超越。BID 广播消息体 MUST 包含 `previousLeaderId` 字段。

#### Scenario: BID 广播带 previousLeaderId
- **WHEN** 新的 BID 广播
- **THEN** 消息体包含 `previousLeaderId` 字段
- **AND** 客户端 O(1) 判断：`previousLeaderId === myUserId` → 显示「⚡ 被超越！」

#### Scenario: 领先时识别
- **WHEN** 用户出价后成为第一名
- **THEN** `bid.userId === myUserId` → 显示「🎉 领先！」

#### Scenario: 重连后重放
- **WHEN** 客户端断线 5 秒后重连
- **THEN** 客户端拉取最近 N 条 BID 广播
- **AND** 重新判断 previousLeaderId 决定 UI 状态

---

### Requirement: 直播源为 mp4 循环
所有竞拍商品 MUST 共用一个 mp4 文件或各自配置，前端 MUST 用 `<video>` 标签循环播放。

#### Scenario: 默认 mp4 兜底
- **WHEN** auction.live_stream_url 为 NULL 或未配置
- **THEN** 前端使用 `/static/livestream/demo.mp4` 作为兜底
- **AND** `<video src autoplay loop muted />` 标签

#### Scenario: 自定义 URL
- **WHEN** 主播在管理后台上传 mp4 并填写 URL
- **THEN** auction.live_stream_url 字段存 URL 字符串
- **AND** 前端使用该 URL 播放

#### Scenario: 字段类型
- **GIVEN** 任何时候查阅 auction 表 schema
- **THEN** live_stream_url 列为 VARCHAR(500)
- **AND** 可扩展到 HLS（URL 形式）

---

### Requirement: 错误码体系
所有 API 错误 MUST 按分层错误码体系返回。错误码字典 MUST 完整列出。

#### Scenario: 业务错误码 4xxx
- **WHEN** 出价过低
- **THEN** 返回 code=40001
- **AND** message 和 data 字段辅助客户端处理

#### Scenario: 防抖错误码 40002
- **WHEN** 2 秒内重复出价
- **THEN** 返回 code=40002
- **AND** 提示"手太快了，休息一下"

#### Scenario: 余额不足 40301
- **WHEN** wallet 余额不足以出价
- **THEN** 返回 code=40301

#### Scenario: 鉴权错误码 41xxx
- **WHEN** JWT 过期或无效
- **THEN** 返回 code=41001

#### Scenario: 限流错误码 429
- **WHEN** 单拍卖 QPS 超过 1000
- **THEN** 返回 HTTP 429
- **AND** 响应头包含 `Retry-After: 1`（秒）

#### Scenario: 错误码字典完整性
- **GIVEN** 任何时候查阅 API 文档
- **THEN** 文档第 3.5 节包含完整的错误码字典
- **AND** 至少 20 个常见错误码被枚举

---

### Requirement: 数据完整性约束
数据库 schema MUST 满足以下约束：bid_record 时间戳毫秒精度、endTime 单一真源、status 字段 ENUM 化、增量字段齐全。

#### Scenario: bid_record 毫秒精度
- **WHEN** 数据库 bid_record.created_at 列
- **THEN** 类型为 DATETIME(3)
- **AND** 1 秒内多次 INSERT 不会因精度冲突而失败

#### Scenario: endTime 单一真源
- **WHEN** 业务判断"拍卖是否还在进行"
- **THEN** 从 Redis `auction:{id}:end_time` 读取可变 endTime（唯一真源）
- **AND** DB `auction.end_time` 保持原始计划不变（仅审计用）
- **AND** 业务代码不直接 UPDATE DB endTime

#### Scenario: status 字段 ENUM 化
- **WHEN** 数据库 auction.status 或 order.status 列
- **THEN** 类型为 ENUM 而非 VARCHAR
- **AND** DB 层防乱写非法状态

#### Scenario: 增量字段
- **WHEN** 数据库 schema 迁移完成
- **THEN** `auction.relist_count INT DEFAULT 0` 字段存在（重拍计数）
- **AND** `auction.actual_end_time DATETIME(3) NULL` 字段存在（实际结束时间）

---

### Requirement: 角色与权限
系统 MUST 区分主播（HOST）、买家（BIDDER）、管理员（ADMIN）三种角色。主播端 API MUST 校验角色和归属。

#### Scenario: 主播端归属校验
- **WHEN** 主播调用 `/api/admin/auction/{id}` 修改商品
- **THEN** 校验 session.user.role = 'HOST'
- **AND** 校验 auction.seller_id = session.userId
- **AND** 校验不通过返回 40301

#### Scenario: 买家调用主播端
- **WHEN** role='BIDDER' 的用户调用 `/api/admin/auction`
- **THEN** 返回 40301

#### Scenario: user 表 role 字段
- **WHEN** 数据库 user 表
- **THEN** 包含 `role ENUM('HOST','BIDDER','ADMIN') NOT NULL DEFAULT 'BIDDER'`
- **AND** v1 阶段注册默认为 BIDDER

---

### Requirement: 用户在线状态
用户在线状态 MUST 基于 ZADD 心跳维护，心跳分数为毫秒时间戳，并 MUST 定期清理过期成员。

#### Scenario: 心跳更新
- **WHEN** WebSocket 收到客户端心跳（每 30 秒）
- **THEN** `ZADD auction:{id}:online_users <now_ms> <userId>`
- **AND** 分数为毫秒时间戳

#### Scenario: 过期清理
- **WHEN** 定期任务（每 30 秒）运行
- **THEN** `ZREMRANGEBYSCORE auction:{id}:online_users 0 (now-30000)` 移除过期成员
- **AND** 在线人数统计不包含过期成员

#### Scenario: 断电 / 关闭浏览器清理
- **WHEN** 客户端连接异常断开（无 clean close）
- **THEN** 上次心跳超过 30 秒后被定期任务清理
- **AND** 不需要客户端主动 remove

---

### Requirement: 数据保留策略
bid_record MUST 按 created_at 范围分区，每季度一个分区。超过 6 个月的数据 MUST 归档到冷表。

#### Scenario: bid_record 归档
- **WHEN** bid_record.created_at 超过 6 个月
- **THEN** 归档到冷表 `bid_record_archive`
- **AND** 主表保留最近 6 个月数据
- **AND** 归档数据仍可按需查询（慢路径）

#### Scenario: 分区策略
- **WHEN** 数据库 bid_record 表
- **THEN** 按 `created_at` 范围分区
- **AND** 每个季度一个分区（`p2026_q1`, `p2026_q2`, ...）
- **AND** `p_future` 兜底分区
