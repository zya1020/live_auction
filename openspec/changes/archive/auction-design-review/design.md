# 关键设计决策

> 本文档记录 6 个关键设计决策的选择 + 理由。**实施阶段如果想推翻任一条，先开评审改这里，不要直接动代码。**

---

## 业务与部署决策（2026-06-01 评审会锁定）

> 决策 1-6 是技术架构选择。决策 7-11 是业务/产品/部署选择，**和决策 1-6 一样有约束力**，推翻前要开评审。

---

## 决策 1：订单生命周期从竞拍状态机中独立

### 选择
- 竞拍状态机（`AuctionStateMachine`）只管 5 个状态：`PENDING / ACTIVE / ENDED / UNSOLD / CANCELLED`
- 订单状态机（`OrderStateMachine`）独立：`PENDING → PAID → CLOSED / REFUNDED / TIMEOUT`
- 两者通过事件总线 / MQ 解耦：竞拍 `→ ENDED` 时发布 `AuctionEndedEvent`，订单服务订阅后建单

### 备选
**A. 合在一个状态机里**（原设计）→ 状态数量 8 个，事件 9 个，转换 14 条。复杂度爆炸，"超时未付款 → 重新上架"这种跨实体流转会污染状态机。

### 理由
- **关注点分离**：竞拍关心"什么时候开拍 / 什么时候结束 / 谁是赢家"；订单关心"什么时候付款 / 什么时候退款 / 什么时候超时"。这两件事的时间尺度完全不同（秒级 vs 分钟~小时级）。
- **可扩展性**：未来加订单状态（如 `PARTIALLY_REFUNDED`）不影响竞拍。
- **状态机清晰度**：5 状态 + 6 事件比 8 状态 + 9 事件好画、好测、好排错。

### 代价
- 跨服务通信：竞拍结束 → 订单服务收到事件 → 建单 → 回写 `auction.order_id`。中间有一致性窗口。
- 解决：建单走 Redisson 锁 + 状态 CAS（防重复建单），最终一致性可以接受（窗口 < 1 秒）。

### 与决策 8 的联动
订单 `TIMEOUT` 后的处理（回到 PENDING 重拍）见决策 8。这里只定义订单状态机本身的边界。

---

## 决策 2：endTime 单一真源 = Redis（可变） + DB（不可变）

### 选择
- **可变 endTime 唯一在 Redis**：`auction:{id}:end_time`（毫秒时间戳），由 BID handler / 兜底定时器更新。
- **DB `auction.end_time` 不可变**：存的是"原始计划结束时间"，仅作审计 / 历史快照。
- **DB 额外存 `auction.actual_end_time` DATETIME(3) NULL**：竞拍实际结束（`→ ENDED`）时一次性写入，永不再变。

### 备选
**A. DB endTime 可变**（原设计）→ 1000 QPS 写同一行，行锁竞争 + 主从延迟秒级，可能出现"主库看到 endTime=T+10s，从库看到 T+5s"，从库读到的 endTime 已经过期但业务认为还在拍。

**B. 用 Redis Hash 存整个 auction 状态** → 可行但粒度粗，原子操作不够灵活。

### 理由
- **写热点隔离**：延时（+30s）走 Redis SET，O(1)。DB 不需要写。
- **读路径简单**：所有"判断拍卖是否还在进行"的逻辑统一从 Redis 读 endTime，再做 `now < endTime` 比较。
- **审计可追溯**：DB 的 `original_end_time` 和 `actual_end_time` 形成完整时间线。

### 代价
- Redis 不可用时系统降级：需要回退到"只读 DB endTime，不接受延时"。
- 解决：Redis 哨兵 / Cluster；`auction.end_time` 仍然作为兜底真源，但禁止 mutate。

---

## 决策 3：反狙杀（自动延时）在 BID handler 内同步触发

### 选择
- 流程：`防抖 → 状态检查 → 取锁 → 价格校验 → 写记录 → **同步延时判断** → 释放锁 → 广播`
- 延时判断逻辑：`if (now + 10s >= currentEndTime && autoExtend) { currentEndTime = currentEndTime + extendSeconds; broadcast EXTEND; }`
- 5 秒轮询降级为**兜底**：`if (auction.status == ACTIVE && now + 10s >= currentEndTime && lastBidTime < now - 5s) { forceEnd → ENDED }`，处理 BID handler 崩溃 / 锁超时等异常情况。

### 备选
**A. 5 秒轮询 + 10 秒阈值**（原设计）→ 有效窗口 5~15 秒，反狙杀严重退化。

**B. 完全靠轮询，不在 BID 内判断** → 极端情况下（轮询周期长 + 阈值大）会漏触发。

### 理由
- **触发器语义**：课题原文"结束前有人出价，时间自动延长"——**出价是触发器**，不是定时器。
- **零延迟**：BID handler 内同步判断 + 立即 broadcast，bidder 看到自己出价成功的同时，整个房间已经看到延时通告，UI 完全一致。
- **兜底防漏**：轮询只处理"BID 成功后但 broadcast 失败 / 锁释放后异常"的边缘情况。

### 代价
- BID handler 多了一次 Redis SET（写 endTime）+ 一次 broadcast。耗时 < 5ms，可接受。
- 需要测试覆盖"T+9.5s 出价必须触发延时"。

---

## 决策 4：WebSocket userId 从 STOMP CONNECT 头解析，不由消息体传

### 选择
- 客户端在 STOMP CONNECT 头携带 JWT（`Authorization: Bearer xxx`）
- `HandshakeInterceptor` 解析 JWT → 把 `userId` 放入 `StompHeaderAccessor` 的 session attributes
- `ChannelInterceptor` 在 `preSend` 阶段把 `userId` 注入到每条入站消息的 session
- **WS 消息体不再包含 `userId`**，服务端用 session 里的 userId 覆盖（即便客户端伪造也无效）
- 前端 `stompClient.connect({ Authorization: 'Bearer xxx' }, ...)` 一行搞定

### 备选
**A. 消息体传 userId**（原设计）→ 任何人都能伪造，是安全洞不是设计风格。

**B. 每条消息都带 JWT** → 网络开销大，STOMP 设计上 CONNECT 头是正确位置。

**C. Cookie-based session** → 跨域 / 小程序兼容性差，JWT 更通用。

### 理由
- **零信任**：客户端任何字段都不可信，userId 必须服务端绑定。
- **STOMP 标准用法**：CONNECT 头就是设计用来传认证信息的，STOMP 规范有 `nativeHeaders` 机制。
- **防重放**：JWT 自带 `exp` + 可选 `jti`，结合 STOMP heartbeat 检测踢出。

### 代价
- 需要正确配置 `HandshakeInterceptor` + `ChannelInterceptor` 的顺序和异常处理。
- WS 鉴权失败的客户端需要明确错误码（如 `41001`）。

---

## 决策 5：倒计时本地计算 + 周期性对时

### 选择
- **服务器只发 `endTimeMs`（绝对毫秒时间戳）** 和 `serverNowMs`（服务器当前毫秒时间戳）
- **客户端**：第一次收到 `endTimeMs` 时计算 `offset = serverNowMs - performance.now()`，之后用 `requestAnimationFrame` 本地倒计
- **TIMER 消息频率降到 30~60 秒**（仅对时校正）
- **关键节点事件**：延时（`EXTEND`）、最后 10 秒警告（`WARNING`）、结束（`FINISHED`）由服务器主动推

### 备选
**A. 整秒 `remainSeconds`**（原设计）→ 无法满足课题"毫秒级同步"硬指标。

**B. 每秒发 TIMER** → 1000 用户 × 每秒 = 1000 msg/s/auction × N 拍卖 = 巨量带宽；且仍做不到毫秒。

**C. SSE / WebRTC 数据通道** → 过度工程。

### 理由
- **真正毫秒级**：本地 rAF 倒计显示精度 16ms（60fps），服务器 100ms 一次也对齐。
- **带宽友好**：1000 用户 × 30 秒一次 TIMER = 33 msg/s/auction。
- **断线恢复友好**：重连后服务端立即推一次 `endTimeMs`，客户端重新对齐。

### 代价
- 客户端多 ~20 行代码（`offset` + rAF loop）。
- 移动端后台 → 前台的 `performance.now()` 跳变需要特殊处理（监听 `visibilitychange` 事件重新拉 `endTimeMs`）。

---

## 决策 6：`OUTBID` / `LEADING` 推送 — 选 B 方案（广播消息带 `previousLeaderId`）

### 选择
- BID 广播消息体加 `previousLeaderId: "10002" | null` 字段
- 客户端收到 BID 广播时：检查 `previousLeaderId === myUserId` → 显示「⚡ 被超越！」；检查 `bid.userId === myUserId` → 显示「🎉 领先！」
- 不引入 `OUTBID` / `LEADING` 单独的定向事件类型

### 备选
**A. 独立的 `OUTBID` / `LEADING` 定向事件** → 服务端需要在 BID handler 内识别"谁是前一名" + 用 `convertAndSendToUser` 推给特定人。简单但要维护"定向推送队列"。

**B. 广播消息带 `previousLeaderId`**（本选择）→ 一次广播，客户端 O(1) 判断，逻辑都在前端。

### 理由
- **减少服务端复杂度**：不需要维护 userId → WebSocket session 的定向路由。
- **天然兼容断线重连**：重连后拉到最近 N 条 BID 广播，自己重放判断即可。
- **B 方案的"作弊"问题**：客户端虽然可以伪造被超越动画，但价格 / 排名都是服务端真值，无法实质作弊。

### 代价
- 客户端逻辑稍多（~30 行处理各种 `previousLeaderId` 情况）。
- 如果前端有"音效 / 震动"等强反馈，需要避免在隐藏标签页里"声音白嫖"——加 `document.visibilityState === 'visible'` 守卫。

---

## 决策 7：模拟钱包扣减（资金模型）

### 选择
- 新增 `wallet` 表：`user_id, balance, frozen_balance, version`（乐观锁版本号）
- 新增 `wallet_transaction` 表：`user_id, type, amount, ref_bid_id, ref_order_id, created_at`，type ∈ {`BID_FREEZE` / `BID_UNFREEZE` / `PAY_DEDUCT` / `PAY_REFUND`}
- 出价时：**冻结**（`frozen_balance += price`，`balance -= price`），不真正扣减
- 出价被超越时：**解冻**（`frozen_balance -= price`，`balance += price`）
- 竞拍成交 + 用户付款时：**扣减**（`frozen_balance -= price`，`balance` 不变）
- 竞拍 `TIMEOUT` 时：**解冻**订单相关的冻结金额
- **不走真实支付**：所有金额是数据库里的数字，没有任何外部支付通道
- 文档开头加声明：「本期为模拟竞拍，资金流为数据库模拟，不涉及真实支付」

### 备选
**A. 纯记录（不动钱）**→ 不需要钱包表，最简单，但课题"绝对不允许一笔出价扣两次钱"无法验证。
**B. 真金白银**→ 训练营不推荐。

### 理由
- **有"扣钱"的语义**但不引入支付合规复杂度
- **能验证"绝对不允许一笔出价扣两次钱"**：每次扣减走 `version` 乐观锁，重复请求会 CAS 失败
- **对前端 UI 有"花钱"感觉**：bidder 看到自己余额减少、出价领先、余额告急，提升沉浸感

### 代价
- 钱包表 + 事务：每个 BID handler 多 1 次 DB 写（`UPDATE wallet SET ... WHERE version=?`）
- 余额不足要拒：出价前 `SELECT balance + frozen_balance`，但有竞态——需要"出价时再冻结"而不是"出价前查余额"
- 退款 / 解冻的回滚逻辑：竞拍状态机多一个事件 `CANCEL_FREEZE`（取消时解冻所有未成交冻结）

---

## 决策 8：流拍 / 超时未付款 → 回到 PENDING 重拍

### 选择
- 订单 `TIMEOUT`（用户 N 分钟内未付款）：
  - 订单状态机：`ORDERED + TIMEOUT → CANCELLED`
  - 竞拍状态机：发布 `AuctionReListEvent` → `auction.status` 从 `ENDED` 回到 `PENDING`
  - **重置出价历史**：`bid_record` 不删（审计用），但 Redis `auction:{id}:current_price` / `ranking` 清空，从 `start_price` 重新开始
  - **解冻所有未成交冻结**（联动决策 7）
  - 推送 `RE_LISTED` WS 事件给所有还连着房间的人

### 备选
**A. 二价递补**（原推荐）→ 更接近真实拍卖，但流程复杂：要给第二名发通知、第二名要确认接受、可能第二名也不要...
**B. 标记 EXPIRED 永不再卖**→ 适合限量孤品，但用户挫败感强。

### 理由
- **状态机最简单**：从 `ENDED` 回 `PENDING` 比"二价递补"的链式触发好实现、好测试
- **符合直播电商常见做法**：抖音/快手直播中"商品重上"很常见
- **v1 时间约束**：二价递补要在状态机里再加 `WAIT_SECOND_BIDDER` / `SECOND_ACCEPTED` / `SECOND_DECLINED` 等状态，超出 4 周开发周期

### 代价
- "重置出价历史" 看起来像"系统清空了"，UX 需要明确告知用户「这件商品重拍，旧出价不再有效」
- 商品可能被反复重拍（如果一直没人付款），需要 `relist_count` 字段做监控
- 不符合传统拍卖规则——未来如果业务方改主意，需要全链路改

---

## 决策 9：延时幅度固定 30 秒

### 选择
- `extend_seconds INT NOT NULL DEFAULT 30`
- 不加 `min` / `max` 列
- 不做"10-30 秒随机"

### 备选
**A. 10-30 秒随机**（原推荐）→ 紧张感更强，但需要 min/max 两列 + 触发时随机选
**B. 固定 10 秒**→ 窗口太短，UI 看不清
**C. 动态自适应**→ 复杂，v1 不做

### 理由
- **简单可预测**：30 秒足够给 UI 显示延时、给用户反应时间、给后端做兜底轮询（5 秒一次）
- **实现成本最低**：schema 不用改、状态机不用加事件
- **可调性**：如果 demo 完觉得太短/太长，schema 一个 `ALTER` 就能改

### 代价
- 反狙杀体验偏弱（30 秒固定 → 玩家可以"卡点 25 秒"出价）
- 解决：v1 demo 可以接受；v2 再升级到随机

---

## 决策 10：直播源用固定 mp4 循环

### 选择
- `auction.live_stream_url VARCHAR(500)`，存 mp4 的 URL（或相对路径 `/static/livestream/demo.mp4`）
- 前端用 `<video src={liveStreamUrl} autoplay loop muted />` 播放
- 演示时所有商品共用一个 mp4，或在管理后台上传不同 mp4

### 备选
**A. Canvas 程序化生成**（原推荐）→ 最有"AI 全栈"特色，但 2 周内实现成本高
**B. HLS 切片**→ 中等复杂度，v1 时间不够
**C. 真实拉流**→ 脱离"模拟"约束

### 理由
- **0 延迟 + 100% 稳定**：mp4 是文件，没有流抖动、网络中断
- **最简单**：前端一行 `<video>` 标签就完事
- **可演示性最强**：导师评审时不会有"流卡了 / 推流失败"的问题
- **保留扩展点**：`live_stream_url` 字段类型是 URL 字符串，未来想升级到 HLS 不需要改 schema

### 代价
- 没有"AI 直播"的特色
- 多个房间共用一个 mp4，UI 看起来"都一样"
- 解决：v1 demo 用 mp4，v2 演示时换成 canvas（如果还有时间）

---

## 决策 11：v1 WebSocket 2 节点部署

### 选择
- v1 部署 **2 个 ws-gateway 实例**（docker compose scale=2）
- **必修 4.2**：Redis Pub/Sub 桥接 + 跨节点房间广播
- Channel 命名规范：`ws:auction:{auctionId}:events`
- 桥接方式：
  - 发送方：`redisTemplate.convertAndSend("ws:auction:{id}:events", payload)`
  - 接收方：`RedisMessageListenerContainer` + `MessageListenerAdapter` → 把消息转给 `SimpMessagingTemplate.convertAndSend("/topic/auction/{id}", payload)`
- 一致性：所有 BID / EXTEND / FINISHED 等广播**先发 Redis Pub/Sub，再回本节点的 STOMP 客户端**（避免本节点双发）

### 备选
**A. 单实例起步**（原推荐）→ 跳过 Pub/Sub 桥接，最快可演示；但课题"1000+ 用户"和"高并发" 的亮点会打折
**B. 完整 K8s 多节点**→ 过度工程

### 理由
- **集群意识是课题的加分项**（"超越基础要求 10 倍"——决策 D5 直接命中这个目标）
- **2 节点是性价比最高的"集群"演示**：能展示 Pub/Sub 桥接、自动重连、节点宕机切换，但不引入 K8s 复杂度
- **真实场景演练**：未来真要扩到 10 节点，2 节点的桥接代码是基础

### 代价
- 多 1~2 天开发：Pub/Sub 桥接、`MessageHandler`、联调
- 引入新故障面：Redis 不可用时整个 WS 集群瘫痪
- 解决：Redis 哨兵 / Cluster、健康检查

---

## 决策之间的依赖关系

```
决策 1（订单独立） ──▶ 影响 决策 3（BID handler 流程）
       │
       └──────────▶ 影响 决策 6（previousLeaderId 来自 BID，不来自订单）
       │
       └──────────▶ 联动 决策 8（TIMEOUT → PENDING 重拍）

决策 2（endTime 真源） ──▶ 决策 3（同步延时判断读 Redis endTime）
       │
       └──────────▶ 决策 5（endTimeMs 从 Redis 读后下发）

决策 4（WS 鉴权） ──▶ 独立（不依赖其他）

决策 5（倒计时本地） ──▶ 决策 2（endTime 怎么存）

决策 7（模拟钱包） ──▶ 决策 1（订单独立）——TIMEOUT 时要解冻冻结金额
       │
       └──────────▶ 决策 3（BID handler 流程）——出价时冻结、超越时解冻

决策 8（流拍回 PENDING） ──▶ 决策 1（订单状态机 TIMEOUT）
       │
       └──────────▶ 决策 7（解冻流程触发点）

决策 9（固定 30s） ──▶ 独立（可随时改）

决策 10（mp4 循环） ──▶ 独立（前端实现细节）

决策 11（2 节点） ──▶ 决策 4（WS 鉴权要在 2 节点都生效）
        │
        └──────────▶ 影响 4.2 必修（Pub/Sub 桥接）
```

> **冲突解决原则**：如果实施时发现决策 A 和决策 B 矛盾，先回来看这张图找依赖关系——大概率是更基础的那个决策需要修订。

---

## 决策的"什么情况下需要重审"

| 决策 | 重审触发条件 |
|------|--------------|
| 1（订单独立） | 引入"竞拍中提前锁单"等强一致性需求 |
| 2（endTime 真源） | 引入"分布式时钟同步"或"专用时序 DB" |
| 3（反狙杀同步） | 业务方明确"延时不能超过 1 次"（v1 允许多次） |
| 4（WS 鉴权） | 引入 OAuth2 / 第三方登录 |
| 5（倒计时本地） | 客户端需要展示"绝对时刻"而不只是"倒计数字" |
| 6（OUTBID 方案 B） | 引入"主播视角"需要看每个 bidder 的情绪变化 |
| 7（模拟钱包） | 业务方要求接真实支付；或要求 v1 不展示余额 UI |
| 8（流拍回 PENDING） | 业务方改主意要"二价递补"；或要求商品最多重拍 N 次 |
| 9（固定 30s） | demo 时导师反馈"太短/太长"；或业务方明确要随机 |
| 10（mp4 循环） | 业务方要求 canvas 程序化生成；或要求真实拉流 |
| 11（2 节点） | 业务方明确 v1 不需要集群；或要求 K8s 多节点 |
