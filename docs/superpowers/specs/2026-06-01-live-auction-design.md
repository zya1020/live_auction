# 抖音电商直播竞拍全栈系统 — 设计文档

> **本期为模拟竞拍，资金流为数据库模拟，不涉及真实支付通道。**
> 钱包表中的余额是数据库里的数字，所有"扣款"操作走 freeze → unfreeze → deduct 三段式，不会调用任何外部支付 API。

**版本**: v1.0  
**日期**: 2026-06-01  
**状态**: 评审稿  
**受众**: 2026 抖音电商 AI 全栈训练营 导师 + TAs  
**Supersedes**: 
- `2026-05-31-live-auction-design.md`（v0 设计文档，已删除）
- `openspec/changes/auction-design-review/`（评审 change，已归档至 `openspec/changes/archive/auction-design-review/`）

---

## 目录

- [第 1 章 背景与目标](#第-1-章-背景与目标)
- [第 2 章 关键设计决策（11 条）](#第-2-章-关键设计决策11-条)
- [第 3 章 系统架构](#第-3-章-系统架构)
- [第 4 章 技术栈](#第-4-章-技术栈)
- [第 5 章 数据模型](#第-5-章-数据模型)
- [第 6 章 状态机](#第-6-章-状态机)
- [第 7 章 实时通信](#第-7-章-实时通信)
- [第 8 章 关键流程](#第-8-章-关键流程)
- [第 9 章 错误码字典](#第-9-章-错误码字典)
- [第 10 章 动画与音效体验](#第-10-章-动画与音效体验)
- [第 11 章 可观测性](#第-11-章-可观测性)
- [第 12 章 数据保留与归档](#第-12-章-数据保留与归档)
- [第 13 章 验收场景](#第-13-章-验收场景)
- [附录 A 修订对照表](#附录-a-修订对照表)
- [附录 B Decisions Locked Reference](#附录-b-decisions-locked-reference)

---

## 第 1 章 背景与目标

### 1.1 课题来源

2026 抖音电商 AI 全栈训练营 — 「实时竞拍大师」直播竞拍全栈系统设计与实现。课题原文见 `抖音电商AI全栈课题-直播竞拍全栈系统.md`。

### 1.2 课题硬指标（必须 100% 满足）

| # | 硬指标 | 本设计回应 |
|---|--------|-----------|
| H1 | 0 元起拍 + 加价幅度 + 封顶价 + 异常取消 | 第 5.2.5 节（`auction_rule` + `CANCELLED` 事件） |
| H2 | 自动延时（结束前出价，延长 10~30 秒） | 第 2.3 决策（30s 固定延时，BID handler 内同步触发） |
| H3 | 毫秒级实时同步 | 第 2.5 决策（`endTimeMs` 绝对时间戳 + 客户端 rAF 倒计） |
| H4 | 100+ 人同时出价不出错（自加压到 1000+） | 第 2.11 决策（2 节点 WS 集群 + Redis Pub/Sub 桥接） |
| H5 | WebSocket 连接稳定 + 自动重连 | 第 7.4 节（心跳 + STOMP reconnect + visibilitychange） |
| H6 | **绝对不允许一笔出价扣两次钱** | 第 2.7 决策（模拟钱包 + `version` 乐观锁 CAS）+ 第 8.1 节 |
| H7 | 倒计时精确到毫秒 | 第 2.5 决策（同 H3） |
| H8 | 不出现数据延迟、页面卡顿、排名错乱 | 第 2.6 决策（`previousLeaderId` 字段 O(1) 判断）+ 第 7.3 节（Pub/Sub 跨节点路由） |

### 1.3 评分亮点（v1 选 2 项）

- ⚡ **高并发架构**：2 节点 WS 集群 + Redis Pub/Sub + 分布式锁 + 限流（**超越基础要求 10 倍**——决策 11）
- 💫 **极致动画 / 音效体验**：领先 / 被超越 / 倒计时 / 成交 / 流播 全链路情绪反馈

> **未选**：AI 工具使用说明（v1 文档不展开，留 README 简述；保留 v2 扩展点）

### 1.4 v1 范围

**IN**:
- 商家 / 主播端 PC 后台：发拍、商品管理、订单管理、取消异常竞拍
- 用户端 H5：直播间、竞拍浏览、出价、排名、成交、模拟支付、历史记录
- 模拟钱包：冻结 / 解冻 / 扣减 / 退款
- 实时通信：STOMP + JWT 鉴权 + 2 节点 Pub/Sub 桥接
- 动画 / 音效：状态机驱动的视觉 + 听觉反馈

**OUT（v2+）**:
- 真实支付通道
- 二价递补（v1 流拍直接回 PENDING 重拍）
- AI 客服 / 出价代理 bot
- 礼物打赏 / 直播间弹幕
- 多语言 / 海外节点
- K8s 编排（v1 用 Docker Compose scale=2）

### 1.5 与决策 1-6 的对应关系

本设计文档在第 2 章给出 11 个关键设计决策。第 1.2 节的硬指标 H1~H8 每一条都映射到具体决策章节或正文章节。

---

## 第 2 章 关键设计决策（11 条）

> **每个决策遵循"选择 / 备选 / 理由 / 代价"四段式**。推翻任一决策前先开评审改本节，不要直接动代码。

### 决策 1：订单生命周期从竞拍状态机中独立

**选择**
- 竞拍状态机（`AuctionStateMachine`）只管 5 个状态：`PENDING / ACTIVE / ENDED / UNSOLD / CANCELLED`
- 订单状态机（`OrderStateMachine`）独立：`PENDING → PAID → CLOSED / REFUNDED / TIMEOUT`
- 两者通过 Redis Pub/Sub 事件总线解耦：竞拍 `→ ENDED` 时发布 `AuctionEndedEvent`，订单服务订阅后建单

**备选**
- A. 合在一个状态机里（原 v0 设计）→ 状态数量 8 个，事件 9 个，转换 14 条。复杂度爆炸，"超时未付款 → 重新上架"这种跨实体流转会污染状态机。

**理由**
- 关注点分离：竞拍关心"什么时候开拍 / 什么时候结束 / 谁是赢家"；订单关心"什么时候付款 / 什么时候退款 / 什么时候超时"。两件事时间尺度完全不同（秒级 vs 分钟~小时级）。
- 可扩展性：未来加订单状态（如 `PARTIALLY_REFUNDED`）不影响竞拍。

**代价**
- 跨服务通信：竞拍结束 → 订单服务收到事件 → 建单 → 回写 `auction.order_id`，中间有一致性窗口。
- 解决：建单走 Redisson 锁 + 状态 CAS（防重复建单），最终一致性窗口 < 1 秒。

---

### 决策 2：endTime 单一真源 = Redis（可变）+ DB（不可变）

**选择**
- **可变 endTime 唯一在 Redis**：`auction:{id}:end_time`（毫秒时间戳），由 BID handler / 兜底定时器更新。
- **DB `auction.end_time` 不可变**：存原始计划结束时间，仅作审计 / 历史快照。
- **DB 额外存 `auction.actual_end_time DATETIME(3) NULL`**：竞拍实际结束（`→ ENDED`）时一次性写入，永不再变。

**备选**
- A. DB endTime 可变（原 v0 设计）→ 1000 QPS 写同一行，行锁竞争 + 主从延迟秒级
- B. 用 Redis Hash 存整个 auction 状态 → 粒度粗，原子操作不够灵活

**理由**
- 写热点隔离：延时（+30s）走 Redis SET，O(1)
- 读路径简单：所有"判断拍卖是否还在进行"的逻辑统一从 Redis 读 endTime
- 审计可追溯：DB 的 `original_end_time` 和 `actual_end_time` 形成完整时间线

**代价**
- Redis 不可用时系统降级：回退到"只读 DB endTime，不接受延时"
- 解决：Redis 哨兵 / Cluster；`auction.end_time` 仍作兜底真源，但禁止 mutate

---

### 决策 3：反狙杀（自动延时）在 BID handler 内同步触发

**选择**
- 流程：`防抖 → 状态检查 → 取锁 → 价格校验 → 写记录 → 同步延时判断 → 释放锁 → 广播`
- 延时判断逻辑：`if (now + 10s >= currentEndTime && autoExtend) { currentEndTime = currentEndTime + 30; broadcast EXTEND; }`
- 5 秒轮询降级为**兜底**：处理 BID handler 崩溃 / 锁超时等异常情况

**备选**
- A. 5 秒轮询 + 10 秒阈值（原 v0 设计）→ 有效窗口 5~15 秒，反狙杀严重退化
- B. 完全靠轮询，不在 BID 内判断 → 极端情况漏触发

**理由**
- 触发器语义：课题原文"结束前有人出价，时间自动延长"——**出价是触发器**，不是定时器
- 零延迟：BID handler 内同步判断 + 立即 broadcast，bidder 看到自己出价成功的同时，整个房间已经看到延时通告，UI 完全一致
- 兜底防漏：轮询只处理"BID 成功后但 broadcast 失败 / 锁释放后异常"的边缘情况

**代价**
- BID handler 多一次 Redis SET（写 endTime）+ 一次 broadcast。耗时 < 5ms，可接受
- 需要测试覆盖"T+9.5s 出价必须触发延时"

---

### 决策 4：WS userId 从 STOMP CONNECT 头解析，不由消息体传

**选择**
- 客户端在 STOMP CONNECT 头携带 JWT（`Authorization: Bearer xxx`）
- `HandshakeInterceptor` 解析 JWT → 把 `userId` 放入 `StompHeaderAccessor` 的 session attributes
- `ChannelInterceptor` 在 `preSend` 阶段把 `userId` 注入到每条入站消息的 session
- **WS 消息体不再包含 `userId`**，服务端用 session 里的 userId 覆盖（即便客户端伪造也无效）
- 前端 `stompClient.connect({ Authorization: 'Bearer xxx' }, ...)` 一行搞定

**备选**
- A. 消息体传 userId（原 v0 设计）→ 任何人都能伪造，是安全洞
- B. 每条消息都带 JWT → 网络开销大
- C. Cookie-based session → 跨域 / 小程序兼容性差

**理由**
- 零信任：客户端任何字段都不可信，userId 必须服务端绑定
- STOMP 标准用法：CONNECT 头就是设计用来传认证信息的
- 防重放：JWT 自带 `exp` + 可选 `jti`，结合 STOMP heartbeat 检测踢出

**代价**
- 需要正确配置 `HandshakeInterceptor` + `ChannelInterceptor` 的顺序和异常处理
- WS 鉴权失败的客户端需要明确错误码（`41001`）

---

### 决策 5：毫秒级倒计时：本地 rAF + 周期性对时

**选择**
- 服务器只发 `endTimeMs`（绝对毫秒时间戳）和 `serverNowMs`（服务器当前毫秒时间戳）
- 客户端：第一次收到 `endTimeMs` 时计算 `offset = serverNowMs - performance.now()`，之后用 `requestAnimationFrame` 本地倒计
- TIMER 消息频率降到 30~60 秒（仅对时校正）
- 关键节点事件：延时（`EXTEND`）、最后 10 秒警告（`WARNING`）、结束（`FINISHED`）由服务器主动推

**备选**
- A. 整秒 `remainSeconds`（原 v0 设计）→ 无法满足课题"毫秒级同步"硬指标
- B. 每秒发 TIMER → 1000 用户 × 每秒 = 巨量带宽

**理由**
- 真正毫秒级：本地 rAF 倒计显示精度 16ms（60fps）
- 带宽友好：1000 用户 × 30 秒一次 TIMER = 33 msg/s/auction
- 断线恢复友好：重连后服务端立即推一次 `endTimeMs`

**代价**
- 客户端多 ~20 行代码（`offset` + rAF loop）
- 移动端后台 → 前台的 `performance.now()` 跳变需要特殊处理（监听 `visibilitychange` 事件重新拉 `endTimeMs`）

---

### 决策 6：OUTBID / LEADING 推送 — 选 B 方案（previousLeaderId 字段）

**选择**
- BID 广播消息体加 `previousLeaderId: "10002" | null` 字段
- 客户端收到 BID 广播时：`previousLeaderId === myUserId` → 显示「⚡ 被超越！」；`bid.userId === myUserId` → 显示「🎉 领先！」
- 不引入独立的 `OUTBID` / `LEADING` 定向事件类型

**备选**
- A. 独立的 `OUTBID` / `LEADING` 定向事件 → 服务端需维护 userId → WebSocket session 的定向路由

**理由**
- 减少服务端复杂度：不需要维护定向推送队列
- 天然兼容断线重连：重连后拉到最近 N 条 BID 广播，自己重放判断即可

**代价**
- 客户端逻辑稍多（~30 行处理各种 `previousLeaderId` 情况）
- "音效 / 震动"等强反馈需要 `document.visibilityState === 'visible'` 守卫，避免隐藏标签页里"声音白嫖"

---

### 决策 7：模拟钱包扣减（资金模型）

**选择**
- 新增 `wallet` 表：`user_id, balance, frozen_balance, version`（乐观锁版本号）
- 新增 `wallet_transaction` 表：`user_id, type, amount, ref_bid_id, ref_order_id, created_at`
- 出价时：**冻结**（`frozen_balance += price`，`balance -= price`）
- 出价被超越时：**解冻**（`frozen_balance -= price`，`balance += price`）
- 竞拍成交 + 用户付款时：**扣减**（`frozen_balance -= price`，`balance` 不变）
- 竞拍 `TIMEOUT` 时：**解冻**所有未成交冻结
- **不走真实支付**：所有金额是数据库里的数字，没有任何外部支付通道

**备选**
- A. 纯记录（不动钱）→ 课题"绝对不允许一笔出价扣两次钱"无法验证
- B. 真金白银 → 训练营不推荐

**理由**
- 有"扣钱"的语义但不引入支付合规复杂度
- 能验证"绝对不允许一笔出价扣两次钱"：每次扣减走 `version` 乐观锁，重复请求会 CAS 失败
- 对前端 UI 有"花钱"感觉：bidder 看到自己余额减少、出价领先、余额告急，提升沉浸感

**代价**
- 钱包表 + 事务：每个 BID handler 多 1 次 DB 写
- 余额不足要拒：出价前 `SELECT balance + frozen_balance`，但有竞态——需要"出价时再冻结"而不是"出价前查余额"

---

### 决策 8：流拍 / 超时未付款 → 回到 PENDING 重拍

**选择**
- 订单 `TIMEOUT`（用户 N 分钟内未付款）：
  - 订单状态机：`ORDERED + TIMEOUT → CANCELLED`
  - 竞拍状态机：发布 `AuctionReListEvent` → `auction.status` 从 `ENDED` 回到 `PENDING`
  - **重置出价历史**：`bid_record` 不删（审计用），但 Redis `auction:{id}:current_price` / `ranking` 清空，从 `start_price` 重新开始
  - **解冻所有未成交冻结**（联动决策 7）
  - 推送 `RE_LISTED` WS 事件给所有还连着房间的人

**备选**
- A. 二价递补 → 流程复杂：要给第二名发通知、第二名要确认接受、可能第二名也不要
- B. 标记 EXPIRED 永不再卖 → 适合限量孤品，但用户挫败感强

**理由**
- 状态机最简单：从 `ENDED` 回 `PENDING` 比"二价递补"的链式触发好实现、好测试
- 符合直播电商常见做法：抖音 / 快手直播中"商品重上"很常见
- v1 时间约束：二价递补要再加 `WAIT_SECOND_BIDDER` / `SECOND_ACCEPTED` 等状态，超出 4 周开发周期

**代价**
- "重置出价历史" 看起来像"系统清空了"，UX 需要明确告知用户
- 商品可能被反复重拍，需要 `relist_count` 字段做监控
- 不符合传统拍卖规则——未来改主意需要全链路改

---

### 决策 9：延时幅度固定 30 秒

**选择**
- `extend_seconds INT NOT NULL DEFAULT 30`
- 不加 `min` / `max` 列
- 不做"10-30 秒随机"

**备选**
- A. 10-30 秒随机（原课题推荐）→ 紧张感更强，但需要 min/max 两列 + 触发时随机选
- B. 固定 10 秒 → 窗口太短，UI 看不清
- C. 动态自适应 → 复杂，v1 不做

**理由**
- 简单可预测：30 秒足够给 UI 显示延时、给用户反应时间、给后端做兜底轮询（5 秒一次）
- 实现成本最低：schema 不用改、状态机不用加事件
- 可调性：demo 完觉得太短/太长，schema 一个 `ALTER` 就能改

**代价**
- 反狙杀体验偏弱（30 秒固定 → 玩家可以"卡点 25 秒"出价）
- 解决：v1 demo 接受；v2 再升级到随机

---

### 决策 10：直播源用固定 mp4 循环

**选择**
- `auction.live_stream_url VARCHAR(500)`，存 mp4 的 URL（或相对路径 `/static/livestream/demo.mp4`）
- 前端用 `<video src={liveStreamUrl} autoplay loop muted />` 播放
- 演示时所有商品共用一个 mp4，或在管理后台上传不同 mp4

**备选**
- A. Canvas 程序化生成 → 最有"AI 全栈"特色，但 2 周内实现成本高
- B. HLS 切片 → 中等复杂度，v1 时间不够
- C. 真实拉流 → 脱离"模拟"约束

**理由**
- 0 延迟 + 100% 稳定：mp4 是文件，没有流抖动、网络中断
- 最简单：前端一行 `<video>` 标签就完事
- 保留扩展点：`live_stream_url` 字段类型是 URL 字符串，未来想升级到 HLS 不需要改 schema

**代价**
- 没有"AI 直播"的特色
- 多个房间共用一个 mp4，UI 看起来"都一样"

---

### 决策 11：v1 部署 2 节点 WS 集群

**选择**
- v1 部署 **2 个 ws-gateway 实例**（docker compose scale=2）
- **必修 7.3**：Redis Pub/Sub 桥接 + 跨节点房间广播
- Channel 命名规范：`ws:auction:{auctionId}:events`
- 发送方：`redisTemplate.convertAndSend("ws:auction:{id}:events", payload)`
- 接收方：`RedisMessageListenerContainer` + `MessageListenerAdapter` → `SimpMessagingTemplate.convertAndSend("/topic/auction/{id}", payload)`
- 一致性：所有广播**先发 Redis Pub/Sub，再回本节点的 STOMP 客户端**（避免本节点双发）

**备选**
- A. 单实例起步（原 v0 隐含）→ 跳过 Pub/Sub 桥接，最快可演示；但"高并发"亮点会打折
- B. 完整 K8s 多节点 → 过度工程

**理由**
- 集群意识是课题的加分项（"超越基础要求 10 倍"）
- 2 节点是性价比最高的"集群"演示：能展示 Pub/Sub 桥接、自动重连、节点宕机切换，但不引入 K8s 复杂度
- 真实场景演练：未来真要扩到 10 节点，2 节点的桥接代码是基础

**代价**
- 多 1~2 天开发：Pub/Sub 桥接、`MessageHandler`、联调
- 引入新故障面：Redis 不可用时整个 WS 集群瘫痪
- 解决：Redis 哨兵 / Cluster、健康检查

---

### 决策之间的依赖关系

```
决策 1（订单独立） ──▶ 影响 决策 3（BID handler 流程）
       │
       └──────────▶ 影响 决策 6（previousLeaderId 来自 BID，不来自订单）
       │
       └──────────▶ 联动 决策 8（TIMEOUT → PENDING 重拍）

决策 2（endTime 真源） ──▶ 决策 3（同步延时判断读 Redis endTime）
       │
       └──────────▶ 决策 5（endTimeMs 从 Redis 读后下发）

决策 4（WS 鉴权） ──▶ 独立

决策 5（倒计时本地） ──▶ 决策 2（endTime 怎么存）

决策 7（模拟钱包） ──▶ 决策 1（订单独立）——TIMEOUT 时要解冻冻结金额
       │
       └──────────▶ 决策 3（BID handler 流程）——出价时冻结、超越时解冻

决策 8（流拍回 PENDING） ──▶ 决策 1（订单状态机 TIMEOUT）
       │
       └──────────▶ 决策 7（解冻流程触发点）

决策 9（固定 30s） ──▶ 独立（可随时改）

决策 10（mp4 循环） ──▶ 独立

决策 11（2 节点） ──▶ 决策 4（WS 鉴权要在 2 节点都生效）
        │
        └──────────▶ 影响 7.3 必修（Pub/Sub 桥接）
```

> **冲突解决原则**：实施时若发现决策 A 和 B 矛盾，先回这张图找依赖——大概率是更基础的那个决策需要修订。

---

## 第 3 章 系统架构

### 3.1 组件图

```
┌─────────────────────────────────────────────────────────────┐
│                       用户端 H5 (React + TS)                │
│  ┌──────────────┐ ┌──────────────┐ ┌──────────────┐         │
│  │  直播间组件  │ │  出价组件    │ │  支付/记录   │         │
│  └──────────────┘ └──────────────┘ └──────────────┘         │
│         │                ▲                  │               │
│         │ STOMP+WS       │ HTTP             │ HTTP          │
└─────────┼────────────────┼──────────────────┼───────────────┘
          │                │                  │
          ▼                │                  ▼
┌──────────────────────┐   │   ┌────────────────────────────┐
│   ws-gateway 集群    │   │   │       API Gateway          │
│   (Spring Boot x2)   │   │   │   (Nginx + rate limit)     │
│                      │   │   └─────────────┬──────────────┘
│  ┌────────────────┐  │   │                 │
│  │ STOMP CONNECT  │  │   │                 ▼
│  │ JWT 解析       │  │   │   ┌────────────────────────────┐
│  │ 房间路由       │  │   │   │    auction-service         │
│  │ 业务消息转发   │  │   │   │    (Spring Boot)           │
│  └────────────────┘  │   │   │                            │
│         │             │   │   │  - 状态机                  │
│         │ Pub/Sub     │   │   │  - BID handler            │
└─────────┼─────────────┘   │   │  - 延时逻辑                │
          │                 │   │  - 建单                    │
          ▼                 │   │  - 钱包                    │
┌──────────────────────┐   │   └────┬──────────────┬────────┘
│  Redis               │   │        │              │
│  - auction:{id}:*    │◀──┼────────┘              │
│  - bid debounce      │   │                       │
│  - ws:auction:*      │   │                       │
│  - distributed lock  │   │                       │
└──────────┬───────────┘   │                       │
           │               │                       │
           ▼               ▼                       ▼
┌─────────────────────────────────────────────────────────────┐
│                       MySQL 8.0                              │
│  user | wallet | wallet_transaction                          │
│  auction | auction_rule | bid_record | order                 │
└─────────────────────────────────────────────────────────────┘
```

### 3.2 部署拓扑

```yaml
# docker-compose.yml 概要
services:
  nginx:
    image: nginx:alpine
    ports: ["80:80", "443:443"]
    # 负责 HTTP 负载均衡 + WS Upgrade 转发

  ws-gateway-1:                    # WS 节点 1
    image: auction:1.0
    command: java -jar app.jar --spring.profiles.active=ws,node1

  ws-gateway-2:                    # WS 节点 2（决策 11）
    image: auction:1.0
    command: java -jar app.jar --spring.profiles.active=ws,node2

  api-gateway:                     # HTTP API 节点
    image: auction:1.0
    command: java -jar app.jar --spring.profiles.active=api

  redis:
    image: redis:7-alpine
    command: redis-server --appendonly yes

  mysql:
    image: mysql:8.0
    command: --default-authentication-plugin=mysql_native_password
```

### 3.3 请求路径（以一次"出价"为例）

```
[1] 用户点击出价 (H5)
   ↓
[2] 客户端 STOMP SEND → /app/auction/{id}/bid
   ↓
[3] ws-gateway 节点收到 STOMP 帧
   ↓
[4] HandshakeInterceptor / ChannelInterceptor 注入 userId
   ↓
[5] BID handler (业务逻辑):
   ├── 防抖键检查（Redis SET NX EX 2）
   ├── auction.status 状态检查（必须 ACTIVE）
   ├── 取 Redisson 分布式锁 lock:auction:{id}:bid
   ├── 价格校验（> current_price，< max_price）
   ├── WalletService.freeze(userId, price, bidId)  ← 决策 7
   ├── INSERT bid_record（含 debounce_key）
   ├── Redis 更新 current_price / ranking
   ├── 同步延时判断（决策 3）：if (now+10s >= endTime) → SET endTime += 30
   ├── 释放锁
   └── return bidId / newCurrentPrice / newEndTime
   ↓
[6] 业务层调用 RedisTemplate.convertAndSend("ws:auction:{id}:events", BID 广播 payload)
   ↓
[7] 所有 ws-gateway 节点的 RedisMessageListenerContainer 收到
   ↓
[8] 每个节点 SimpMessagingTemplate.convertAndSend("/topic/auction/{id}", payload)
   ↓
[9] 连接到该节点的所有 H5 客户端收到 STOMP MESSAGE
   ↓
[10] 客户端触发 UI 更新（领先 / 被超越动画 / 倒计时重置）
```

### 3.4 同步广播 vs MQ 异步

| 路径 | 用途 | 选型 |
|------|------|------|
| 出价 → BID 广播 | 实时反馈（< 100ms） | **同步**：BID handler 内直接 Redis Pub/Sub |
| 延时触发 | 同 BID 广播 | **同步**：决策 3 |
| 订单建单 | 最终一致（< 1s 窗口可接受） | 异步：Pub/Sub 事件 + 订单服务消费 |
| 钱包 transaction 落库 | 必须持久 | 同步：DB 写在 BID handler 同事务内 |
| 主播取消 | 实时反馈 | **同步**：Pub/Sub 广播 CANCELLED |
| 审计 / push 通知 / 邮件 | 非实时 | 异步：MQ（v2 引入） |

> **v1 不用 MQ**：决策 3 要求同步广播，v1 用 Redis Pub/Sub 即足够。RocketMQ 在 v2 引入用于非实时任务。

---

## 第 4 章 技术栈

### 4.1 后端

| 组件 | 选型 | 版本 | 用途 |
|------|------|------|------|
| 语言 | Java | 17 | LTS |
| 框架 | Spring Boot | 3.2.x | 容器 + 自动配置 |
| WebSocket | Spring WebSocket + STOMP | 6.1.x | 实时通信 |
| 鉴权 | Spring Security + JJWT | 6.x + 0.12.x | JWT 生成 / 解析 |
| 持久化 | Spring Data JPA + Hibernate | 3.2.x | ORM |
| 数据库 | MySQL | 8.0 | 主库 |
| 迁移 | Flyway | 9.x | schema 版本管理 |
| 缓存 / 锁 / Pub/Sub | Redisson | 3.27.x | Redis 客户端 |
| 状态机 | Spring StateMachine | 4.0.x | 竞拍 / 订单状态机 |
| 校验 | jakarta.validation | 3.x | 入参校验 |
| JSON | Jackson | 2.15.x | 序列化 |
| 日志 | Logback + logstash-logback-encoder | 7.x | 结构化日志 |
| 指标 | Micrometer + Prometheus | 1.12.x | 指标暴露 |

### 4.2 前端

| 组件 | 选型 | 用途 |
|------|------|------|
| 框架 | React | 18.x |
| 语言 | TypeScript | 5.x |
| 构建 | Vite | 5.x |
| WS 客户端 | @stomp/stompjs | 7.x |
| 状态管理 | Zustand | 4.x（轻量） |
| 路由 | React Router | 6.x |
| UI 组件 | Ant Design Mobile | 5.x（H5） |
| 动画 | Framer Motion | 11.x（领先 / 被超越 / 倒计时动效） |
| 音效 | Web Audio API + Howler.js | 9.x（出价音 / 成交音） |
| 时间 | Day.js | 1.x |

### 4.3 中间件

| 组件 | 选型 | 用途 |
|------|------|------|
| 数据库 | MySQL 8.0 | 业务数据 |
| 缓存 / Pub/Sub / 锁 | Redis 7.x | 多用途 |
| 反向代理 | Nginx 1.25 | HTTP + WS Upgrade 负载均衡 |
| 容器 | Docker Compose 2.x | 编排 |
| 监控 | Prometheus + Grafana | 指标展示（v1.1 引入） |

### 4.4 工具链

| 工具 | 用途 |
|------|------|
| Maven 3.9 | 后端构建 |
| pnpm 8 | 前端构建 |
| Flyway | DB 迁移 |
| JUnit 5 + Testcontainers | 集成测试 |
| Mockito | 单元测试 |
| k6 | 压测（T3.1 性能验证） |

---

## 第 5 章 数据模型

### 5.1 ER 图

```
                ┌────────┐
                │  user  │
                └────┬───┘
                     │ 1
       ┌─────────────┼──────────────┬──────────────┐
       │ 1           │ 1            │ 1            │ 1
       ▼             ▼              ▼              ▼
   ┌────────┐  ┌──────────┐  ┌─────────────┐  ┌──────────┐
   │ wallet │  │ bid_record│ │    order    │  │  auction │
   └────────┘  └──────────┘  └─────────────┘  └────┬─────┘
                                                     │ 1
       ┌──────────────────────────────────────┐      │ 1
       │  wallet_transaction                  │      │
       │  (ref_bid_id, ref_order_id 多向 1)    │      │
       └──────────────────────────────────────┘      │
                                                     ▼
                                              ┌──────────────┐
                                              │ auction_rule │
                                              │ (1:1)        │
                                              └──────────────┘
```

### 5.2 表结构

#### 5.2.1 `user`（用户表）

```sql
CREATE TABLE user (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    phone VARCHAR(20) UNIQUE NOT NULL,
    nickname VARCHAR(50) NOT NULL,
    avatar VARCHAR(500),
    role ENUM('HOST', 'BIDDER', 'ADMIN') NOT NULL DEFAULT 'BIDDER',
    created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    INDEX idx_user_phone (phone),
    INDEX idx_user_role (role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

> **决策 4.1**：v1 注册默认为 `BIDDER`，主播通过后台手动设置（不暴露注册入口）。

#### 5.2.2 `wallet`（钱包表，决策 7）

```sql
CREATE TABLE wallet (
    user_id BIGINT PRIMARY KEY,
    balance DECIMAL(12,2) NOT NULL DEFAULT 0 CHECK (balance >= 0),
    frozen_balance DECIMAL(12,2) NOT NULL DEFAULT 0 CHECK (frozen_balance >= 0),
    version INT NOT NULL DEFAULT 0,
    updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    FOREIGN KEY (user_id) REFERENCES user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

> `version` 字段用于乐观锁。`UPDATE wallet SET balance=?, frozen_balance=?, version=version+1 WHERE user_id=? AND version=?` 失败即 CAS 失败 → 转换为业务错误码 40301 或 40002。

#### 5.2.3 `wallet_transaction`（钱包流水表）

```sql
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
```

#### 5.2.4 `auction`（竞拍商品表）

```sql
CREATE TABLE auction (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    seller_id BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL,
    cover_url VARCHAR(500),
    description TEXT,
    live_stream_url VARCHAR(500),  -- 决策 10：mp4 URL 字符串
    status ENUM('PENDING', 'ACTIVE', 'ENDED', 'UNSOLD', 'CANCELLED') NOT NULL DEFAULT 'PENDING',
    start_time DATETIME(3) NOT NULL,         -- 计划开始时间
    end_time DATETIME(3) NOT NULL,           -- 决策 2：原始计划结束时间（不可变）
    actual_end_time DATETIME(3) NULL,         -- 决策 2：实际结束时间（一次性写入）
    relist_count INT NOT NULL DEFAULT 0,    -- 决策 8：重拍次数
    current_end_time_ms BIGINT NULL,         -- 冗余字段：Redis endTime 同步到 DB 用于排查
    created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    FOREIGN KEY (seller_id) REFERENCES user(id),
    INDEX idx_auction_status_time (status, start_time, end_time),
    INDEX idx_auction_seller (seller_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

#### 5.2.5 `auction_rule`（竞拍规则表）

```sql
CREATE TABLE auction_rule (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    auction_id BIGINT UNIQUE NOT NULL,
    start_price DECIMAL(12,2) NOT NULL DEFAULT 0 CHECK (start_price >= 0),
    increment DECIMAL(12,2) NOT NULL CHECK (increment > 0 AND increment <= 10000),
    max_price DECIMAL(12,2) NULL CHECK (max_price IS NULL OR max_price > start_price),
    auto_extend BOOLEAN NOT NULL DEFAULT TRUE,
    extend_seconds INT NOT NULL DEFAULT 30,    -- 决策 9：固定 30 秒
    duration_seconds INT NOT NULL DEFAULT 300 CHECK (duration_seconds > 0 AND duration_seconds <= 86400),
    pay_timeout_seconds INT NOT NULL DEFAULT 1800 CHECK (pay_timeout_seconds >= 60),
    FOREIGN KEY (auction_id) REFERENCES auction(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

> 拆表理由：v1 可考虑合表；保留拆表是为未来规则版本化留余地（决策备注）。

#### 5.2.6 `bid_record`（出价记录表）

```sql
CREATE TABLE bid_record (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    auction_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    price DECIMAL(12,2) NOT NULL CHECK (price >= 0),
    debounce_key VARCHAR(64) NOT NULL,  -- MD5(auction_id + user_id + floor(now_ms / 2000))
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),  -- 决策 H6 关联：毫秒精度
    FOREIGN KEY (auction_id) REFERENCES auction(id),
    FOREIGN KEY (user_id) REFERENCES user(id),
    UNIQUE INDEX uk_bid_debounce (auction_id, user_id, debounce_key),  -- 防抖兜底
    INDEX idx_bid_auction_time (auction_id, created_at DESC),
    INDEX idx_bid_user (user_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
PARTITION BY RANGE (TO_DAYS(created_at)) (
    PARTITION p2026_q2 VALUES LESS THAN (TO_DAYS('2026-07-01')),
    PARTITION p2026_q3 VALUES LESS THAN (TO_DAYS('2026-10-01')),
    PARTITION p2026_q4 VALUES LESS THAN (TO_DAYS('2027-01-01')),
    PARTITION p_future VALUES LESS THAN MAXVALUE
);
```

> **关键修复（v0 → v1）**：`created_at` 从 `DATETIME`（秒级）改为 `DATETIME(3)`（毫秒级），配合 `debounce_key` 列双重防抖。1 秒内连点 5 次只有 1 次能写库成功。

#### 5.2.7 `order`（订单表）

```sql
CREATE TABLE order_tbl (  -- 关键词 "order" 在 MySQL 是保留字，加后缀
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
    UNIQUE INDEX uk_order_auction (auction_id),  -- 决策 H6 关联：防重复建单
    INDEX idx_order_buyer (buyer_id, created_at DESC),
    INDEX idx_order_status (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

> **关键修复（v0 → v1）**：加 `UNIQUE INDEX uk_order_auction(auction_id)`，配合状态 CAS 防止并发建单。

### 5.3 Redis 键设计

| Key Pattern | 类型 | TTL | 说明 |
|------------|------|-----|------|
| `auction:{id}:current_price` | String | 拍卖结束 + 1h | 当前价（DECIMAL 字符串） |
| `auction:{id}:end_time` | String | 拍卖结束 + 1h | **可变 endTime**（毫秒时间戳） |
| `auction:{id}:ranking` | ZSet | 拍卖结束 + 1h | 排名（score=price, member=userId） |
| `auction:{id}:online_users` | ZSet | — | 在线用户（score=心跳毫秒时间戳） |
| `auction:{id}:debounce_users` | Set | — | 当前 2s 防抖窗内的用户（去重辅助） |
| `bid:{userId}:{auctionId}:last` | String | 2s | 防抖键 |
| `lock:auction:{id}:bid` | — | 5s | Redisson 分布式锁（自动续期） |
| `lock:auction:{id}:end` | — | 10s | 竞拍结束处理锁 |
| `lock:auction:{id}:cancel` | — | 5s | 取消处理锁 |
| `lock:auction:{id}:create_order` | — | 5s | 建单锁（决策 1） |
| `ws:auction:{id}:events` | Pub/Sub channel | — | 跨节点 WS 广播（决策 11） |

### 5.4 约束总结

| 表 | 关键约束 | 决策来源 |
|----|----------|----------|
| `bid_record` | `DATETIME(3)`, `UNIQUE(auction_id, user_id, debounce_key)`, 分区 | H6 / H8 / 决策 7 |
| `order` | `UNIQUE(auction_id)`, `status ENUM` | H6 / 决策 1 |
| `auction` | `status ENUM`, `end_time` 不可变, `actual_end_time` 一次性 | 决策 2 |
| `auction_rule` | `increment > 0 AND <= 10000`, `extend_seconds DEFAULT 30` | 决策 9 / 4 档 #3.8 |
| `user` | `role ENUM('HOST','BIDDER','ADMIN')` | 4 档 #3.1 |
| `wallet` | `version` 乐观锁, `balance >= 0` | 决策 7 |

---

## 第 6 章 状态机

### 6.1 AuctionStateMachine（5 状态 + 7 事件）

```
                    ┌─────────────┐
         START ────▶│   PENDING   │◀────── (AuctionReListEvent, 决策 8)
                    └──────┬──────┘
                           │ START (到 start_time)
                           ▼
                    ┌─────────────┐
         BID ──────▶│   ACTIVE    │────── CANCEL ────▶ CANCELLED
         (loop)     │             │
                    └─┬───────┬───┘
              END(no bid)   END(w/ bid) | HIT_MAX
                │              │         │
                ▼              ▼         ▼
            UNSOLD         ENDED ◀──────┘
                              │
                  OrderSvc   │
                  建单        │
                              ▼
                         (订单状态机)
```

**状态定义**：

| 状态 | 含义 | 持续时间 |
|------|------|---------|
| `PENDING` | 待开始（计划时间内未到 start_time） | 秒~小时 |
| `ACTIVE` | 进行中 | 秒~小时（含延时） |
| `ENDED` | 正常结束（有人出价或封顶成交） | → 立即转订单状态机 |
| `UNSOLD` | 流拍（无人出价） | → 终态（管理员可手动重新上架） |
| `CANCELLED` | 主播取消 | → 终态 |

**事件定义**：

| 事件 | 触发 | 源状态 → 目标状态 |
|------|------|------------------|
| `START` | 当前时间 ≥ start_time 且 status='PENDING' | PENDING → ACTIVE |
| `BID` | 用户出价成功 | ACTIVE → ACTIVE（loop） |
| `EXTEND` | 延时条件命中（决策 3） | ACTIVE → ACTIVE（endTime += 30） |
| `END` | 当前时间 ≥ end_time 且有出价 | ACTIVE → ENDED |
| `END` | 当前时间 ≥ end_time 且无出价 | ACTIVE → UNSOLD |
| `HIT_MAX` | 出价 ≥ max_price | ACTIVE → ENDED |
| `CANCEL` | 主播调用取消端点 | PENDING / ACTIVE → CANCELLED |
| `RE_LIST` | 订单 TIMEOUT（决策 8） | ENDED → PENDING |

> **决策 4 档 #2.5**：v1 删除 `PAUSED` 状态、`PAUSE` / `RESUME` 事件。如未来需保留，需补"暂停时剩余时长怎么算"。

### 6.2 OrderStateMachine（5 状态 + 3 事件；v1 实际用 4 状态）

```
                    ┌─────────────┐
   AuctionEnded ───▶│   PENDING   │
                    └─┬───────┬───┘
              PAY  │         │ TIMEOUT (pay_timeout_seconds)
                   ▼         ▼
              ┌────────┐  ┌──────────┐
              │  PAID  │  │ TIMEOUT  │── 发布 AuctionReListEvent
              └────┬───┘  └──────────┘
                   │ 完成 / 退款
                   ▼
              ┌────────┐
              │ CLOSED │  (或 REFUNDED)
              └────────┘
```

**状态定义**：

| 状态 | 含义 |
|------|------|
| `PENDING` | 待支付（竞拍结束 → 立即建单） |
| `PAID` | 模拟支付成功（`/api/order/{id}/pay` 端点触发） |
| `CLOSED` | 已完成（PAID 后系统收尾，v1 立即转 CLOSED） |
| `REFUNDED` | 已退款（v1 不使用，预留 v2 取消后退款） |
| `TIMEOUT` | 支付超时（默认 30 分钟）→ 触发 AuctionReListEvent |

**事件定义**：

| 事件 | 触发 | 源状态 → 目标状态 |
|------|------|------------------|
| `PAY` | `/api/order/{id}/pay` 端点 | PENDING → PAID → CLOSED（v1 立即） |
| `TIMEOUT` | pay_timeout_seconds 到达 | PENDING → TIMEOUT → 发 AuctionReListEvent |

### 6.3 状态转换表

#### AuctionStateMachine

| 当前状态 | 事件 | 条件 | 目标状态 | 副作用 |
|----------|------|------|----------|--------|
| PENDING | START | now >= start_time | ACTIVE | 广播 START，写 Redis endTime |
| ACTIVE | BID | 价格合法 | ACTIVE | wallet.freeze，写 bid_record，Redis 更新，广播 BID，可能 EXTEND |
| ACTIVE | END | now >= end_time 且有 bid | ENDED | 建单（订单 PENDING），广播 FINISHED |
| ACTIVE | END | now >= end_time 且无 bid | UNSOLD | 广播 FINISHED（带 status=UNSOLD） |
| ACTIVE | HIT_MAX | price >= max_price | ENDED | 建单（订单 PENDING），广播 FINISHED |
| ACTIVE | CANCEL | 主播调用 | CANCELLED | 解冻所有未成交冻结，广播 CANCELLED |
| PENDING | CANCEL | 主播调用 | CANCELLED | 广播 CANCELLED |
| ENDED | RE_LIST | 订单 TIMEOUT 事件 | PENDING | 清 Redis current_price / ranking，broadcast RE_LISTED |

#### OrderStateMachine

| 当前状态 | 事件 | 条件 | 目标状态 | 副作用 |
|----------|------|------|----------|--------|
| (none) | CREATE | AuctionEndedEvent | PENDING | INSERT order，UNIQUE(auction_id) 兜底 |
| PENDING | PAY | `/api/order/{id}/pay` 调用 | PAID → CLOSED | wallet.deduct（frozen → 0），写 wallet_transaction |
| PENDING | TIMEOUT | 定时任务：now >= paid_deadline | TIMEOUT | 发 AuctionReListEvent |

---

## 第 7 章 实时通信

### 7.1 WS 鉴权契约（决策 4）

**握手**：
```
GET /ws/auction HTTP/1.1
Upgrade: websocket
Connection: Upgrade
Sec-WebSocket-Key: ...
Sec-WebSocket-Protocol: v12.stomp
Authorization: Bearer <JWT>          ← 决策 4：JWT 放在 HTTP 头
```

**STOMP CONNECT 帧**：
```
CONNECT
accept-version:1.2
host:localhost
heart-beat:10000,10000
Authorization:Bearer <JWT>          ← 也可在 STOMP 头
```

**服务端处理**：
1. `HandshakeInterceptor` 解析 JWT → 校验 `exp`、`signature`
2. 把 `userId` 注入到 `StompHeaderAccessor` 的 session attributes
3. `ChannelInterceptor.preSend` 阶段：每条入站消息的 session 都带 `userId`
4. BID 消息体不包含 `userId`，controller 通过 `@AuthenticationPrincipal` 拿

**失败处理**：
- JWT 缺失 / 过期 / 签名错 → 握手失败 401，错误码 `41001`
- 不创建 session

### 7.2 WS 消息类型与 schema

所有消息统一格式：
```json
{
  "type": "BID" | "EXTEND" | "WARNING" | "FINISHED" | "CANCELLED" | "RE_LISTED" | "TIMER" | "PONG",
  "auctionId": "20001",
  "serverNowMs": 1717180800000,
  "data": { ... }
}
```

#### BID（出价广播）

**广播时机**：BID handler 写库成功后立即 broadcast（同步路径，决策 3.4）

```json
{
  "type": "BID",
  "auctionId": "20001",
  "serverNowMs": 1717180800123,
  "data": {
    "bidId": "30001",
    "userId": "10001",
    "nickname": "竞拍达人",
    "price": 150,
    "previousLeaderId": "10002",     ← 决策 6
    "ranking": 1,
    "currentPrice": 150,
    "newEndTimeMs": 1717181130000
  }
}
```

#### EXTEND（延时通知）

```json
{
  "type": "EXTEND",
  "auctionId": "20001",
  "serverNowMs": 1717180800123,
  "data": {
    "oldEndTimeMs": 1717181100000,
    "newEndTimeMs": 1717181130000,
    "extendSeconds": 30,
    "triggerUserId": "10001"
  }
}
```

#### WARNING（最后 10 秒警告）

```json
{
  "type": "WARNING",
  "auctionId": "20001",
  "serverNowMs": 1717180800123,
  "data": { "remainMs": 9876 }
}
```

#### FINISHED（竞拍结束）

```json
{
  "type": "FINISHED",
  "auctionId": "20001",
  "serverNowMs": 1717181100000,
  "data": {
    "result": "SOLD" | "UNSOLD" | "CANCELLED",
    "winnerId": "10001" | null,
    "winnerNickname": "竞拍达人" | null,
    "finalPrice": 150 | null,
    "orderId": "40001" | null
  }
}
```

#### CANCELLED（主播取消）

```json
{
  "type": "CANCELLED",
  "auctionId": "20001",
  "serverNowMs": 1717180800123,
  "data": {
    "reason": "主播取消" | "异常下架",
    "refundStatus": "PROCESSING" | "COMPLETED"
  }
}
```

#### RE_LISTED（流拍重拍，决策 8）

```json
{
  "type": "RE_LISTED",
  "auctionId": "20001",
  "serverNowMs": 1717180800123,
  "data": {
    "relistCount": 1,
    "newStartPrice": 0,
    "message": "商品已重拍，旧出价不再有效"
  }
}
```

#### TIMER（对时校正，决策 5）

```json
{
  "type": "TIMER",
  "auctionId": "20001",
  "serverNowMs": 1717180800000,
  "data": {
    "endTimeMs": 1717181130000
  }
}
```

**频率**：30~60 秒一次（不再是 v0 的 5 秒）。

#### PONG（心跳响应）

```json
{ "type": "PONG", "serverNowMs": 1717180800000 }
```

### 7.3 房间级路由（2 节点 Pub/Sub 桥接，决策 11）

**Channel 命名**：`ws:auction:{auctionId}:events`

**发送方**（任意节点）：
```java
redisTemplate.convertAndSend("ws:auction:20001:events", bidBroadcastPayload);
```

**接收方**（每个 ws-gateway 节点都有 `RedisMessageListenerContainer`）：
```java
@Bean
public RedisMessageListenerContainer redisContainer(
    RedisConnectionFactory factory,
    MessageListenerAdapter listener
) {
    RedisMessageListenerContainer container = new RedisMessageListenerContainer();
    container.setConnectionFactory(factory);
    container.addMessageListener(listener, topic("ws:auction:*:events"));  // pattern subscribe
    return container;
}

@Component
public class WsBroadcastListener implements MessageListener {
    private final SimpMessagingTemplate stomp;
    private final String nodeId;
    
    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel());  // e.g., "ws:auction:20001:events"
        String auctionId = channel.split(":")[2];
        // 本节点: 找出本节点连到该房间的所有 session，转发
        // 简化: STOMP /topic/auction/{id} 是 pub-sub, 重复转发一次即可
        stomp.convertAndSend("/topic/auction/" + auctionId, payload);
    }
}
```

**一致性保证**：所有广播都走 Pub/Sub 发送，**本节点也会从自己的 Pub/Sub 订阅者收到一次**（Redis 行为），不会出现双发。

### 7.4 心跳 / 重连 / 在线

**心跳**：
- 客户端 → 服务端：每 30 秒 STOMP heartbeat
- 服务端 → 客户端：5 秒内 STOMP heartbeat 响应
- 双向超时：断连

**重连**：
- STOMP 客户端自动重连（`@stomp/stompjs` 的 `reconnectDelay`）
- 重连成功后：拉取 `GET /api/auction/{id}/state` 获取最新状态（endTimeMs / currentPrice / topBids）
- 前端重放：最近 N 条 BID 广播（从 server 拉或本地缓存），重新判断 previousLeaderId

**可见性**（移动端关键）：
```javascript
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') {
    // 重新拉 endTimeMs 对齐
    auctionStore.realignTimer();
  }
});
```

**在线状态**（决策 4 档 #3.5）：
- 客户端每 30 秒发心跳 → 服务端 `ZADD auction:{id}:online_users <now_ms> <userId>`
- 定期任务（每 30 秒）：`ZREMRANGEBYSCORE auction:{id}:online_users 0 (now-30000)` 清理过期
- 断电 / 关浏览器：上次心跳 30 秒后被自动清理

### 7.5 限流

| 维度 | 算法 | 限流值 | 决策 |
|------|------|--------|------|
| per-auction | 令牌桶（Redisson `RRateLimiter`） | 1000 QPS | 课题硬指标 H4 / 决策 11 |
| per-user-per-auction | 令牌桶 | 每 2 秒 1 个 | 决策 4 档 #4.3 + 1.3 防抖 |

**超限响应**：
```http
HTTP/1.1 429 Too Many Requests
Retry-After: 1
Content-Type: application/json
{
  "code": 42901,
  "message": "出价过于频繁，请稍后再试",
  "data": { "retryAfterMs": 1000 }
}
```

**前端处理**：
- 收到 429 → 按钮置灰 `Retry-After` 毫秒
- 收到 40002（防抖）→ 按钮置灰 2 秒，提示"手太快了"

---

## 第 8 章 关键流程

### 8.1 出价处理（核心流程，决策 3）

```
[客户端 STOMP SEND /app/auction/{id}/bid] {price: 160}
        │
        ▼
[ws-gateway ChannelInterceptor.preSend] 注入 userId
        │
        ▼
[BID handler]
  1. auctionId, userId, price 入参校验 (40001 if invalid)
  2. Redis 防抖检查: SET bid:{u}:{a}:last 1 NX EX 2 → 失败返回 40002
  3. Redis 查 auction:{id}:status → 必须 ACTIVE (40003 if not)
  4. 取 Redisson 锁 lock:auction:{id}:bid (5s 自动续期, 等待 100ms)
  5. 锁内：
     a. 重新读 auction:{id}:current_price (锁外读的可能已过期)
     b. 价格校验：price > current_price 且 price < max_price (40001)
     c. WalletService.freeze(userId, price, bidId) → CAS 失败返回 40301
     d. INSERT bid_record (auction_id, user_id, price, debounce_key=MD5(...))
        → UNIQUE 冲突返回 40002
     e. Redis 更新：
        - SET auction:{id}:current_price {price}
        - ZADD auction:{id}:ranking {price} {userId}
        - ZADD auction:{id}:online_users {now} {userId}
     f. previousLeaderId = ZREVRANGE auction:{id}:ranking 0 1 WITHSCORES 的第 2 名
     g. 同步延时判断（决策 3）：
        newEndTime = GET auction:{id}:end_time
        if (now + 10_000 >= newEndTime && autoExtend) {
          newEndTime = newEndTime + 30_000
          SET auction:{id}:end_time {newEndTime} EX 86400
          // 不需要 UPDATE DB endTime（决策 2）
          // 异步更新 DB current_end_time_ms 用于排查
        }
     h. 释放锁
  6. 构造 BID 广播 payload（含 previousLeaderId, newEndTimeMs）
  7. redisTemplate.convertAndSend("ws:auction:{id}:events", payload)  ← 决策 3 同步路径
  8. 构造 response {bidId, currentPrice, ranking, newEndTimeMs}
  9. return response
```

**HIT_MAX 分支**：在步骤 5.b 之后增加 `if (price >= max_price)` → 触发 `HIT_MAX` 事件 → 状态机转 ENDED → 建单 → 广播 FINISHED。

**CAS 并发保障（决策 7）**：WalletService.freeze 用 `UPDATE wallet SET balance=balance-?, frozen_balance=frozen_balance+?, version=version+1 WHERE user_id=? AND version=?`，受影响行数 0 即 CAS 失败 → 重试 1 次 → 仍失败返回 40301。

### 8.2 自动延时的兜底（5 秒轮询）

```
[Scheduled Task / 每 5 秒]
  for each auction where status = 'ACTIVE':
    endTime = GET auction:{id}:end_time
    if (endTime == null) continue
    if (now < endTime - 10_000) continue
    if (now < endTime) continue  // 还在拍，不强制结束
    // 决策 3 兜底：endTime 已到 但 BID handler 没触发 END
    lastBidTime = GET auction:{id}:last_bid_time
    if (lastBidTime != null && now - lastBidTime < 5_000) {
      // 5 秒内有人出价，让 BID handler 自己处理（避免重复触发）
      continue
    }
    // 强制结束
    triggerEvent(auctionId, END)  // 走状态机的 END 路径
```

> 主路径仍是 BID handler 内同步触发（决策 3），5 秒轮询**只**处理 BID handler 崩溃 / 锁超时 / Redis 写入失败的边缘情况。

### 8.3 竞拍结束 → 订单创建

```
[AuctionStateMachine: ACTIVE + END → ENDED]
        │
        ▼
[AuctionEndHandler]
  1. 取 lock:auction:{id}:end (10s)
  2. 校验 auction.status == 'ACTIVE' (CAS 防御)
  3. 校验无 in-flight BID handler（Redis SETNX bid_inflight:{id}）
  4. 更新 auction: status=ENDED, actual_end_time=now
  5. ZREVRANGE auction:{id}:ranking 0 0 → winnerId, finalPrice
  6. 构造 FINISHED 广播 payload
  7. 广播 FINISHED
  8. release lock

[异步：订单服务 / 内嵌逻辑] (决策 1：状态机解耦)
  1. INSERT INTO order_tbl (auction_id, buyer_id, final_price, status='PENDING')
     → UNIQUE(auction_id) 冲突时查询已存在 order_id 复用
  2. UPDATE auction SET order_id = ? WHERE id = ? (可选，简化查询)
  3. 启动 OrderPayTimeoutTask（30 分钟后检查）
```

**去重保障**：
- DB 层：`UNIQUE INDEX uk_order_auction(auction_id)` 防止并发建单
- 应用层：状态 CAS `WHERE status = 'PENDING' AND auction_id = ?`
- 锁层：`lock:auction:{id}:create_order` 串行化

### 8.4 模拟支付

```
[POST /api/order/{id}/pay]
        │
        ▼
[OrderPayHandler]
  1. 校验 session.userId == order.buyerId (40302 if not)
  2. 校验 order.status == 'PENDING' (40401 if not)
  3. 取 lock:order:{id}
  4. 状态机转 PENDING + PAY → PAID → CLOSED
  5. WalletService.deduct(buyerId, price, orderId)
     → UPDATE wallet SET frozen_balance=frozen_balance-? WHERE user_id=?
     → INSERT wallet_transaction (type='PAY_DEDUCT', amount=price, ref_order_id=orderId)
  6. UPDATE order SET status='PAID', paid_at=now, paid_amount=price, payment_method='MOCK', transaction_id=MOCK-{UUID} WHERE id=?
  7. 立即 UPDATE order SET status='CLOSED' (v1 简化：PAID 后直接 CLOSED)
  8. 释放锁
  9. return order
```

> **声明**：v1 不接真实支付通道。`payment_method='MOCK'` 字段强制约束。模拟支付 = 立即成功 + DB 扣减。

### 8.5 流拍重拍（决策 8）

```
[OrderPayTimeoutTask / 每 60 秒扫描]
  for each order where status = 'PENDING' and created_at + pay_timeout_seconds < now:
    1. 取 lock:order:{id}
    2. 状态机转 PENDING + TIMEOUT → TIMEOUT
    3. 释放锁
    4. 发 AuctionReListEvent (Redis Pub/Sub 事件)
       → channel: auction:{id}:relist

[AuctionReListHandler]
  1. 校验 auction.status == 'ENDED'
  2. UPDATE auction SET status='PENDING', relist_count=relist_count+1
  3. DEL auction:{id}:current_price
  4. DEL auction:{id}:ranking
  5. 保留 auction:{id}:end_time（决策 8：从原始 end_time 开始算）
     实际：SET auction:{id}:end_time = original_end_time
  6. 广播 RE_LISTED 事件
  7. WalletService.unfreezeAll(auctionId)
     → for each bid_record: unfreeze(userId, price, bidId)
     → INSERT wallet_transaction (type='BID_UNFREEZE', amount=price, ref_bid_id=bidId)
```

### 8.6 主播取消

```
[POST /api/admin/auction/{id}/cancel] {reason: "..."}
        │
        ▼
[CancelHandler]
  1. 校验 role=HOST 且 seller_id=session.userId (40301 if not)
  2. 校验 status in ('PENDING', 'ACTIVE') (40004 if not)
  3. 取 lock:auction:{id}:cancel
  4. 状态机转 CANCELLED
  5. DEL auction:{id}:end_time
  6. WalletService.unfreezeAll(auctionId)（同 8.5）
  7. 广播 CANCELLED {reason, refundStatus: 'PROCESSING'}
  8. 异步：所有 unfreeze 完成后，广播 CANCELLED {refundStatus: 'COMPLETED'} (v1.1)
  9. 释放锁
```

---

## 第 9 章 错误码字典

### 9.1 体系

| 段 | 含义 | HTTP |
|----|------|------|
| `0` | 成功 | 200 |
| `1xxx` | 通用客户端错误（参数缺失、格式错） | 400 |
| `4xxx` | 业务规则错误（出价过低、防抖、未开始） | 400 / 409 |
| `403xx` | 资源 / 权限错误（余额不足、归属错） | 403 |
| `404xx` | 资源不存在 | 404 |
| `41xxx` | 鉴权错误（JWT 无效、过期） | 401 |
| `429xx` | 限流 | 429 |
| `5xxx` | 服务端错误 | 500 |

### 9.2 字典

| 错误码 | 名称 | HTTP | 触发条件 | 客户端处理 |
|--------|------|------|----------|-----------|
| `0` | OK | 200 | 成功 | 正常处理 |
| `10001` | 参数缺失 | 400 | 必填字段为空 | 红字提示对应字段 |
| `10002` | 参数格式错 | 400 | 类型不匹配（如 price 非数字） | 红字提示 |
| `10003` | 请求体过大 | 413 | body > 1MB | 拒绝 |
| `40001` | 出价过低 | 400 | price <= current_price | 提示 `minBidPrice` |
| `40002` | 出价防抖 | 429 | 2 秒内重复出价 | 提示"手太快了"，按钮置灰 2s |
| `40003` | 拍卖未开始 | 409 | status != 'ACTIVE' | 提示"拍卖已结束 / 未开始" |
| `40004` | 拍卖已结束 | 409 | status = 'ENDED' / 'CANCELLED' / 'UNSOLD' | 灰按钮 |
| `40005` | 超过封顶价 | 400 | price > max_price | 提示 max_price |
| `40301` | 余额不足 | 403 | wallet.balance < price | 提示"余额不足，去充值"（v1 模拟） |
| `40302` | 越权操作 | 403 | 订单 buyerId != session.userId | "无权操作此订单" |
| `40401` | 订单不存在 | 404 | order not found | 404 页面 |
| `40402` | 拍卖不存在 | 404 | auction not found | 404 页面 |
| `41001` | JWT 缺失 / 过期 | 401 | 无 Authorization 头 | 跳登录 |
| `41002` | JWT 签名错 | 401 | signature 不匹配 | 跳登录 |
| `41003` | WS 鉴权失败 | 1008 | STOMP 握手时 JWT 解析失败 | 提示"连接失败，请重新登录" |
| `42901` | 单拍卖 QPS 限流 | 429 | per-auction 令牌桶耗尽 | 提示"太拥挤了，稍后再试" |
| `42902` | 单用户限流 | 429 | per-user 令牌桶耗尽 | 提示"手太快了"，按钮置灰 |
| `42903` | IP 限流 | 429 | per-ip QPS 超限 | 提示 |
| `50001` | 内部异常 | 500 | 未捕获异常 | 提示"系统繁忙，请稍后再试" |
| `50002` | Redis 不可用 | 503 | Redis 连接失败 | 提示"服务降级中" |
| `50003` | MySQL 不可用 | 503 | MySQL 连接失败 | 提示"服务降级中" |
| `50004` | 分布式锁超时 | 504 | Redisson 锁等待 > 5s | 提示"系统繁忙，请重试" |

**统一响应格式**：
```json
{
  "code": 40001,
  "message": "出价必须高于当前价",
  "data": {
    "minBidPrice": 160,
    "currentPrice": 150
  }
}
```

---

## 第 10 章 动画与音效体验

> **评分亮点之一**。前端反馈质量是用户感知"实时竞拍"的关键。

### 10.1 前端反馈状态机

| 触发事件 | 反馈类型 | 时长 | 强度 |
|----------|---------|------|------|
| 收到 BID 自己领先 | 🎉 "领先！" + 渐变金框 + 短音效 `success.mp3` | 800ms | 高 |
| 收到 BID 自己被超越 | ⚡ "被超越！" + 红色震动（200ms）+ 短音效 `outbid.mp3` | 600ms | 中 |
| 收到 EXTEND | ⏰ "延时 30 秒" + 时钟摇摆动画 | 1500ms | 中 |
| 倒计时 ≤ 10s | 🚨 时间变红 + 心跳节奏音效 `tick.mp3`（每秒） | 持续 | 高 |
| 收到 FINISHED SOLD | 🏆 礼花 + 大字"恭喜成交" + 音效 `win.mp3` | 3000ms | 高 |
| 收到 FINISHED UNSOLD | 💨 "流拍" + 淡出 | 2000ms | 低 |
| 收到 CANCELLED | 🚫 "主播取消" + 退款进度条 | 2000ms | 中 |
| 收到 RE_LISTED | 🔄 "商品重拍" + 提示 toast | 2500ms | 中 |
| 出价按钮点击 | 短按压反馈 + 倒计时遮罩 | 100ms | 低 |
| 余额不足 | 💸 红色抖动 + toast | 1500ms | 中 |

### 10.2 关键动效（实现细节）

#### 10.2.1 领先 / 被超越（决策 6 配合）

```typescript
// 收到 BID 广播
onBidBroadcast(bid: BidBroadcast) {
  if (bid.userId === currentUserId) {
    // 我刚出价成功
    if (bid.ranking === 1) {
      triggerFeedback('LEADING');  // 🎉
    } else {
      triggerFeedback('RANKED', { rank: bid.ranking });  // 排名 N
    }
  } else if (bid.previousLeaderId === currentUserId) {
    // 我被超越了
    triggerFeedback('OUTBID');  // ⚡
    if (document.visibilityState === 'visible') {
      playSound('outbid.mp3');
      if (navigator.vibrate) navigator.vibrate(200);
    }
  }
}
```

#### 10.2.2 倒计时（决策 5）

```typescript
// 首次收到 endTimeMs
const offset = bid.serverNowMs - performance.now();
let endTimeMs = bid.data.endTimeMs;

function tick() {
  const now = performance.now() + offset;
  const remainMs = Math.max(0, endTimeMs - now);
  setCountdownDisplay(remainMs);
  if (remainMs > 0) requestAnimationFrame(tick);
}
requestAnimationFrame(tick);

// TIMER 对时（30~60s 一次）
onTimer(timer: TimerMessage) {
  offset = timer.serverNowMs - performance.now();
  endTimeMs = timer.data.endTimeMs;
}

// EXTEND
onExtend(extend: ExtendMessage) {
  endTimeMs = extend.data.newEndTimeMs;
  triggerFeedback('EXTEND');
}
```

### 10.3 音效设计

| 音效 | 时长 | 音量 | 触发 |
|------|------|------|------|
| `bid.mp3` | 200ms | -10dB | 自己出价成功 |
| `outbid.mp3` | 300ms | -5dB | 被超越 |
| `tick.mp3` | 50ms | -20dB | 倒计时最后 10s（每秒） |
| `extend.mp3` | 500ms | -8dB | 延时 |
| `win.mp3` | 1500ms | 0dB | 自己成交 |
| `sold.mp3` | 1000ms | -3dB | 竞拍结束（任意） |

**实现**：Howler.js 预加载，`<audio>` 标签静音自动播放，Howler 提供 `play()` API。

**降级**：移动端 iOS Safari 首次需要用户交互后才能播放 → 在用户首次点击出价按钮时一次性解锁 AudioContext。

**静音选项**：用户设置开关 → localStorage 持久化 → Howler.volume(0) / volume(1)。

### 10.4 性能考虑

| 措施 | 描述 |
|------|------|
| **节流** | 收到 BID 广播时，UI 更新走 `requestAnimationFrame` 批处理，避免 1000 用户连发卡顿 |
| **GPU 加速** | 关键动画用 `transform: translate3d` / `opacity`，不触发 layout |
| **音效池** | 同一音效预创建 3 个 `<audio>` 实例，循环复用避免创建开销 |
| **可访问性** | 所有动效 `prefers-reduced-motion: reduce` 时降级为纯文字提示 |

### 10.5 与 visibilitychange 配合

```typescript
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') {
    // 重新拉 endTimeMs 对齐（决策 5）
    stompClient.send('/app/auction/state', {}, { auctionId: currentAuctionId });
  } else {
    // 切到后台，停止音效
    Howler.mute(true);
  }
});
```

---

## 第 11 章 可观测性

### 11.1 结构化日志

**Logback 配置**（`logback-spring.xml`）：
- 控制台：人读格式
- 文件：`/var/log/auction/app.json`，logstash-encoder 格式

**关键字段**（每条日志）：

| 字段 | 说明 |
|------|------|
| `timestamp` | ISO 8601 毫秒 |
| `level` | INFO / WARN / ERROR |
| `traceId` | 32 位 hex（MD5 简版） |
| `auctionId` | 业务上下文（如有） |
| `userId` | 业务上下文（如有） |
| `event` | 事件名（如 `BID_RECEIVED` / `BID_REJECTED_DEBOUNCE`） |
| `latencyMs` | 处理耗时 |
| `result` | `SUCCESS` / `FAIL_<code>` |
| `errorCode` | 业务错误码（如果失败） |
| `message` | 人读描述 |

**示例**：
```json
{
  "timestamp": "2026-06-01T18:30:00.123Z",
  "level": "INFO",
  "traceId": "a1b2c3d4...",
  "auctionId": "20001",
  "userId": "10001",
  "event": "BID_ACCEPTED",
  "latencyMs": 12,
  "result": "SUCCESS",
  "message": "Bid 160 accepted, new rank 1"
}
```

### 11.2 关键指标（Micrometer + Prometheus）

| 指标名 | 类型 | 标签 | 用途 |
|--------|------|------|------|
| `auction.bid.qps` | Counter | `auction_id` | 每秒出价数（分拍卖） |
| `auction.bid.reject_rate` | Gauge | `reason` | 出价拒绝率（防抖/价格/状态） |
| `auction.bid.latency` | Timer | — | BID handler 处理耗时 |
| `auction.extend.count` | Counter | `auction_id` | 延时触发次数 |
| `auction.wallet.freeze.fail` | Counter | — | 钱包 CAS 失败次数（监控 40301 频度） |
| `auction.ws.connections` | Gauge | `node` | 每节点 WS 连接数 |
| `auction.ws.broadcast.latency` | Timer | — | Pub/Sub → 客户端接收的端到端延迟 |
| `auction.order.create.duplicate` | Counter | — | UNIQUE 冲突触发次数（应 < 1/day） |
| `auction.order.timeout` | Counter | `auction_id` | 订单超时触发次数（决策 8） |

**暴露**：`/actuator/prometheus`（v1.1 接入 Grafana；v1 仅暴露端点 + 临时 `curl` 检查）。

### 11.3 traceId 透传

- HTTP：`X-Trace-Id` 头
- STOMP CONNECT：`traceId` native header
- 服务端：`MDC.put("traceId", ...)` 写入 Logback context
- 跨服务（订单服务调用、Pub/Sub 消息）：traceId 作为事件 payload 字段

### 11.4 健康检查

| 端点 | 检查 | 失败影响 |
|------|------|----------|
| `GET /actuator/health/liveness` | 进程存活 | 容器重启 |
| `GET /actuator/health/readiness` | MySQL / Redis 可达 | 摘流（nginx upstream） |
| `GET /actuator/health/custom` | Redisson 锁、Pub/Sub 端到端 | 摘流 |

---

## 第 12 章 数据保留与归档

### 12.1 bid_record 分区（v0 已有，v1 完善）

```sql
-- v1 增加季度粒度
PARTITION BY RANGE (TO_DAYS(created_at)) (
    PARTITION p2026_q2 VALUES LESS THAN (TO_DAYS('2026-07-01')),
    PARTITION p2026_q3 VALUES LESS THAN (TO_DAYS('2026-10-01')),
    PARTITION p2026_q4 VALUES LESS THAN (TO_DAYS('2027-01-01')),
    PARTITION p_future VALUES LESS THAN MAXVALUE
);
```

### 12.2 冷表归档

- **触发**：每月 1 号凌晨 3 点的 cron 任务
- **策略**：`created_at` < now - 6 months → 移动到 `bid_record_archive` 表（无分区）
- **查询路径**：审计查询走 `bid_record_archive`，响应时间可接受 < 1s

```sql
-- 归档示例
INSERT INTO bid_record_archive
SELECT * FROM bid_record WHERE created_at < DATE_SUB(NOW(), INTERVAL 6 MONTH);
-- 按主键 + 索引删除（避免长事务）
DELETE FROM bid_record WHERE id IN (
    SELECT id FROM (
        SELECT id FROM bid_record
        WHERE created_at < DATE_SUB(NOW(), INTERVAL 6 MONTH)
        LIMIT 10000
    ) t
);
```

### 12.3 监控指标

- `auction.bid_record.size`：表行数（Prometheus Gauge from `information_schema.TABLES.TABLE_ROWS`）
- 告警：> 1000 万行触发预归档

### 12.4 其他表

| 表 | 保留策略 |
|----|---------|
| `wallet_transaction` | 永久（合规需要） |
| `order` | 永久 |
| `auction` | 永久 |
| `user` | 永久 |
| `auction_rule` | 跟随 auction |

---

## 第 13 章 验收场景

### 13.1 硬指标验收

| 场景 | 期望 | 自动化 |
|------|------|--------|
| H1 规则 0 元起拍 | start_price=0 时第一笔出价 0.01 成功 | 单测 |
| H1 加价幅度 | 出价 price 必须是 current_price + increment | 单测 |
| H1 封顶价 | 出价 price >= max_price 立即成交 | 单测 |
| H1 主播取消 | ACTIVE → CANCELLED，已出价用户收到 CANCELLED 事件 | 集成测试 |
| H2 自动延时 | endTime - now < 10s 时出价，endTime += 30s | 单测（T+9.5s 出价） |
| H3 毫秒级同步 | 1000 用户同时出价，所有人在 100ms 内看到 BID 广播 | k6 压测 |
| H4 1000+ 用户 | 1000 并发连接，WS 不掉线 | k6 压测 |
| H5 自动重连 | 网络断开 5 秒后重连，状态自动恢复 | E2E 测试 |
| H6 不扣两次 | 100 个并发出价，wallet.version CAS 只允许 1 个成功 | 单测（决策 7 验证） |
| H7 毫秒倒计时 | 客户端 rAF 倒计 16ms 精度，TIMER 对时漂移 < 50ms | 端到端测试 |
| H8 排名一致 | 所有客户端看到的 top-10 排名完全一致 | k6 压测 |

### 13.2 状态机验收

| 场景 | 期望 |
|------|------|
| 正常开拍 | 到达 start_time → ACTIVE，广播 START |
| 正常成交 | 到达 end_time 且有 bid → ENDED + 建单 + 广播 FINISHED |
| 流拍 | 到达 end_time 且无 bid → UNSOLD + 广播 FINISHED（status=UNSOLD） |
| 封顶成交 | 出价 ≥ max_price → ENDED + 建单 + 广播 FINISHED |
| 主播取消 | ACTIVE → CANCELLED + 解冻 + 广播 CANCELLED |
| 流拍重拍 | 订单 TIMEOUT → auction 回 PENDING + 清 Redis + 广播 RE_LISTED |
| 状态非法转换 | 任何 ACTIVE + PAUSE 尝试被 ENUM 约束拒绝 |

### 13.3 WS 验收

| 场景 | 期望 |
|------|------|
| JWT 缺失握手 | 401，错误码 41001 |
| JWT 过期握手 | 401，错误码 41001 |
| BID 消息无 userId | 服务端用 session.userId 注入 |
| 跨节点广播 | bidder 1 在 node A，bidder 2 在 node B，都能收到 BID |
| 心跳超时断连 | 30s 无心跳 → STOMP 关闭 |
| 重连状态恢复 | 重连后立即拉 `GET /api/auction/{id}/state` 对齐 |
| visibilitychange | 切回前台立即重新对时 |

### 13.4 钱包验收

| 场景 | 期望 |
|------|------|
| 正常冻结 | balance 500 → 400, frozen 0 → 100, version +1 |
| 余额不足 | balance 500, 出价 600 → 40301，不写 bid_record |
| 被超越解冻 | frozen 100 → 0, balance 400 → 500, 写 BID_UNFREEZE |
| 并发 100 出价 | 100 个并发，每个 100，balance 100 → 最多 1 个成功 |
| 模拟支付扣减 | frozen -price, balance 不变, 写 PAY_DEDUCT |
| 取消解冻 | 所有未成交 bid_record 都解冻，wallet_transaction 写 BID_UNFREEZE |

### 13.5 错误码验收

| 错误码 | 触发 | 客户端处理 |
|--------|------|-----------|
| 40001 | price <= current_price | 提示 minBidPrice |
| 40002 | 2 秒内重复 | 按钮置灰 2s |
| 40003 | 拍卖未开始 | 提示"未开始" |
| 40301 | 余额不足 | 提示 + 跳充值页（v1 占位） |
| 41001 | JWT 过期 | 跳登录 |
| 42901 | 单拍卖 QPS 超限 | 提示 + 退避 |
| 50001 | 内部异常 | 提示"系统繁忙" |

---

## 附录 A 修订对照表

> v0 (`2026-05-31-live-auction-design.md`) → v1 修订映射。所有 27 条原缺口都已在本设计文档的对应章节处理。

### A.1 一档硬伤（5 条）

| # | v0 位置 | 缺口 | 修订位置 |
|---|---------|------|----------|
| 1.1 | v0 §2.1 `bid_record` | `DATETIME` 秒级精度 | §5.2.6 `DATETIME(3)` + `debounce_key` |
| 1.2 | v0 §2.1 `order` | 无 `UNIQUE(auction_id)` | §5.2.7 `uk_order_auction` |
| 1.3 | v0 §4.4 WS BID | 消息体传 userId | §7.1 STOMP CONNECT 头 JWT |
| 1.4 | v0 §6.1 出价流程 | 5s 轮询 + 10s 阈值 | §8.1 决策 3 BID 内同步触发 |
| 1.5 | v0 §4.4 TIMER | 整秒 `remainSeconds` | §7.2 TIMER `endTimeMs` + 决策 5 客户端 rAF |

### A.2 二档逻辑漏洞（5 条）

| # | v0 位置 | 缺口 | 修订位置 |
|---|---------|------|----------|
| 2.1 | v0 §5 状态机 | `PAY` / `PAY_COMPLETE` 命名错位 | §6.1 / §6.2 拆 Auction / Order 状态机 |
| 2.2 | v0 §4.4 WS | 无 `CANCELLED` 事件 | §7.2 CANCELLED 消息 |
| 2.3 | v0 §5 状态机 | 缺 `HIT_MAX` 事件 | §6.1 HIT_MAX |
| 2.4 | v0 §6 endTime 三处来源 | 无真源定义 | §2 决策 2 Redis 真源 |
| 2.5 | v0 §5 PAUSED 状态 | 范围蔓延 | §6.1 v1 删除 PAUSED |

### A.3 三档功能缺口（8 条）

| # | v0 位置 | 缺口 | 修订位置 |
|---|---------|------|----------|
| 3.1 | v0 §2.1 `user` | 无 `role` 字段 | §5.2.1 `role ENUM('HOST','BIDDER','ADMIN')` |
| 3.2 | v0 §2.1 `auction` | 无 `live_stream_url` | §5.2.4 + 决策 10 |
| 3.3 | v0 §4.4 WS | 无 OUTBID/LEADING | §7.2 BID `previousLeaderId` + 决策 6 |
| 3.4 | v0 全文 | 无错误码字典 | 第 9 章 |
| 3.5 | v0 §2.3 `online_users` | SADD 无 TTL | §7.4 ZADD + 定期清理 |
| 3.6 | v0 全文 | 无钱包模型 | §5.2.2/3 + 决策 7 |
| 3.7 | v0 §3.4 订单 | 无支付契约 | §8.4 + §5.2.7 支付字段 |
| 3.8 | v0 §2.1 `auction_rule` | 无 `increment` 业务约束 | §5.2.5 CHECK 约束 |

### A.4 四档架构细节（9 条）

| # | v0 位置 | 缺口 | 修订位置 |
|---|---------|------|----------|
| 4.1 | v0 §6.4 | 同步广播 vs MQ 不清 | §3.4 决策表 |
| 4.2 | v0 §7 部署 | 无 STOMP 集群路由 | §7.3 + 决策 11 |
| 4.3 | v0 §6.4 | 限流算法未指定 | §7.5 令牌桶 + Redisson |
| 4.4 | v0 §2.1 `auction.end_time` | DB 写热点 | §2 决策 2 Redis 真源 |
| 4.5 | v0 §2.1 拆表 | `auction` / `auction_rule` 拆表理由 | §5.2.5 注释 |
| 4.6 | v0 §2.1 `status VARCHAR` | DB 层不防乱写 | §5.2 ENUM 化 |
| 4.7 | v0 §6.3 | 无超时未付款兜底 | §8.5 决策 8 流拍重拍 |
| 4.8 | v0 全文 | 无可观测性 | 第 11 章 |
| 4.9 | v0 §2.4 | 无数据保留 | 第 12 章 |

---

## 附录 B Decisions Locked Reference

> 2026-06-01 评审会拍板的 11 个关键决策。所有后续工作以此为准。推翻任一条前先开评审改第 2 章。

| 决策 ID | 主题 | 选择 | 章节 | 影响 |
|---------|------|------|------|------|
| **D1** | 订单生命周期 | 独立状态机 | §2 决策 1 / §6.2 | 状态机数量 2，事件 10；订单服务独立部署 |
| **D2** | endTime 真源 | Redis 可变 / DB 不可变 | §2 决策 2 / §5.2.4 | DB endTime 写热点消除；新增 `actual_end_time` |
| **D3** | 反狙杀触发器 | BID 内同步触发 | §2 决策 3 / §8.1 / §8.2 | BID handler 多 5ms；兜底轮询 5s |
| **D4** | WS userId 来源 | STOMP CONNECT 头 JWT | §2 决策 4 / §7.1 | HandshakeInterceptor + ChannelInterceptor 链 |
| **D5** | 倒计时精度 | 本地 rAF + 周期性对时 | §2 决策 5 / §7.2 TIMER | 客户端 ~20 行 rAF 代码；TIMER 30~60s 一次 |
| **D6** | OUTBID 推送 | 广播带 `previousLeaderId` | §2 决策 6 / §7.2 BID | 客户端 ~30 行判断逻辑；无定向事件 |
| **D7** | 资金模型 | 模拟钱包扣减 | §2 决策 7 / §5.2.2-3 / §8.1 | 新增 wallet 2 表 + WalletService 3 个方法 |
| **D8** | 流拍处理 | 回到 PENDING 重拍 | §2 决策 8 / §8.5 / §6.1 | 状态机 ENDED→PENDING；新增 RE_LISTED 事件 |
| **D9** | 延时幅度 | 固定 30 秒 | §2 决策 9 / §5.2.5 | schema `extend_seconds INT DEFAULT 30` |
| **D10** | 直播源 | mp4 循环 | §2 决策 10 / §5.2.4 | 新增 `live_stream_url`；前端 `<video>` 标签 |
| **D11** | WS 集群 | 2 节点 + Pub/Sub 桥接 | §2 决策 11 / §7.3 | Redis Pub/Sub 桥接 + 跨节点路由 |

> **联动关系**：见 §2 "决策之间的依赖关系" 图。  
> **重审触发条件**：见各决策小节末尾"代价"段。

---

**文档结束**  
如有修订意见，请在本文件末尾追加 `## 修订记录` 小节标注。
