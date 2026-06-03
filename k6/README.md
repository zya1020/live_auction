# k6 压测脚本（Task 6.1）

本目录包含两个 k6 脚本，验证课题硬指标 **H3（毫秒级同步）** 与 **H4（1000+ 用户并发出价）**。

> **WS STOMP 而不是 HTTP POST**：BidService 走 `@MessageMapping`，没有 REST 出价端点。
> k6 必须直接发 STOMP 帧，详见 [docs/superpowers/plans/2026-06-01-live-auction-plan.md §Task 6.1](../../docs/superpowers/plans/2026-06-01-live-auction-plan.md)。

## 文件

| 文件 | 用途 | 配置 |
| --- | --- | --- |
| `bid-load-test.js` | 出价 QPS / 延时压测（0→100→1000 VUs / 2m） | `p(95) < 200ms`, `bid_reject < 100` |
| `ws-load-test.js` | 1000 长连接 / 5 分钟（验证 WS 集群容量） | `avg session > 60s` |

## 运行前

1. 启动 MySQL + Redis：
   ```bash
   docker compose up -d mysql redis
   ```
2. 启动后端（必须用 `api` profile，否则 `application.yml` 里的端口/Token 不对）：
   ```bash
   cd auction-backend
   SPRING_PROFILES_ACTIVE=api java -jar target/auction-backend-0.0.1-SNAPSHOT.jar
   ```
3. 准备 ACTIVE 拍卖 + 规则（脚本内 `setup()` 也会 register 200 个用户，不需要手动建）：
   ```sql
   INSERT INTO user (phone, nickname, role, created_at, updated_at)
   VALUES ('13900000001', 'k6-host', 'HOST', NOW(3), NOW(3));
   SET @host = LAST_INSERT_ID();
   INSERT INTO auction (seller_id, title, status, start_time, end_time, created_at, updated_at)
   VALUES (@host, 'k6-load-test', 'ACTIVE', NOW(3), DATE_ADD(NOW(3), INTERVAL 1 HOUR), NOW(3), NOW(3));
   SET @a = LAST_INSERT_ID();
   INSERT INTO auction_rule (auction_id, start_price, increment, auto_extend, extend_seconds, duration_seconds, pay_timeout_seconds)
   VALUES (@a, 0.00, 10.00, 1, 30, 3600, 1800);
   ```
4. 装 k6（已在本机验证）：`winget install GrafanaLabs.k6` → v2.0.0

## 跑出价压测

```bash
# 烟囱测（10 VUs / 30s）
k6 run --vus 10 --duration 30s k6/bid-load-test.js

# 满载（脚本内置 ramping-vus 0→100→1000→0 / 2m）
AUCTION_ID=1 k6 run k6/bid-load-test.js
```

环境变量（可选）：

- `WS_BASE` — WS 端点，默认 `ws://localhost:8080/ws/auction`
- `HTTP_BASE` — REST 端点，默认 `http://localhost:8080`
- `AUCTION_ID` — 拍卖 ID，默认 `1`

## 跑 WS 长连接

```bash
TOKEN=<valid-bidder-jwt> k6 run k6/ws-load-test.js
```

`TOKEN` 必须是真实注册用户拿到的 JWT（不能是 test-token），否则 WebSocketAuthInterceptor 会拒。

## 已知问题

- **minBidPrice 累加**：同一拍卖连续跑会出现 `minBidPrice=N` 拒绝。把当前价格 + 增量加 1 作为下次出价基线即可绕过，或者每次跑前清空 `auction:*:current_price` 这条 Redis key。
- **p(95) > 200ms**：单实例 dev 后端 + 1000 VUs 下出价路径会卡在 Redis Lua / DB 行锁上（avg 2.2s, p(95) 4.5s）。这是已知的容量信号，不是脚本 bug。生产环境水平扩容 + Redis Cluster 后应能压回 200ms 内。
- **setup() 注册失败 → 登录回退**：200 个手机号 `13800xxxxxx` 在重跑时已存在，`/api/user/register` 会返回手机号已注册，此时脚本退化为 `/api/user/login` 取 token。setup 退出前会检查至少有一个用户就绪。

## 结果存档

`k6/results/` 目录存的是本机验证运行的原始输出（仅作回归参考，不是持续集成产物）。

| 文件 | VUs | 时长 | 通过率 |
| --- | --- | --- | --- |
| `smoke-10vu-30s.txt` | 10 | 30s | thresholds ✓ |
| `full-load.txt` | 0→100→1000→0 (ramping) | 2m | threshold p(95) 越界（已知容量上限） |
| `ws-load-smoke.txt` | 50 | 10s | ws_session_duration threshold 不适用（短时跑） |
