# 抖音电商直播竞拍系统 — 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 4 周内交付 2026 抖音电商 AI 全栈训练营课题「实时竞拍大师」全栈系统，覆盖 8 条课题硬指标 + 2 项评分亮点（高并发 + 动画音效）。

**Architecture:** Spring Boot 3.2 + Spring WebSocket(STOMP) + Spring StateMachine + Spring Data JPA + MySQL 8.0 + Flyway + Redisson(Redis 7) + Docker Compose 2 节点 ws-gateway 集群。React 18 + TypeScript + Vite + @stomp/stompjs + Zustand + Framer Motion + Howler.js。Redis Pub/Sub 跨节点房间广播，模拟钱包三段式（freeze/unfreeze/deduct）保证「绝对不重复扣款」。

**Tech Stack:** Java 17 / Spring Boot 3.2.x / MySQL 8.0 / Redis 7 / Redisson 3.27 / Flyway 9 / Spring StateMachine 4.0 / React 18 / TypeScript 5 / Vite 5 / @stomp/stompjs 7 / Framer Motion 11 / Howler 9 / Docker Compose 2 / k6

**参考设计文档:** `docs/superpowers/specs/2026-06-01-live-auction-design.md`（每个任务标注对应章节）

---

## 目录

- [Phase 0: 基础设施（Foundation）](#phase-0-基础设施foundation)
- [Phase 1: 后端核心（Backend Core）](#phase-1-后端核心backend-core)
- [Phase 2: 实时通信（Real-time）](#phase-2-实时通信real-time)
- [Phase 3: 订单与支付（Order & Payment）](#phase-3-订单与支付order--payment)
- [Phase 4: 前端（Frontend）](#phase-4-前端frontend)
- [Phase 5: 集成与打磨（Integration & Polish）](#phase-5-集成与打磨integration--polish)
- [Phase 6: 压测与验收（Stress & Validation）](#phase-6-压测与验收stress--validation)

---

## 文件结构总览

### 后端 `auction-backend/`

```
auction-backend/
├── pom.xml
├── Dockerfile
├── docker-compose.yml
├── src/main/java/com/auction/
│   ├── AuctionApplication.java
│   ├── config/         # Redis, WebSocket, Security, Redisson, Observability
│   ├── domain/
│   │   ├── user/       # User, UserService, UserController
│   │   ├── wallet/     # Wallet, WalletTransaction, WalletService（决策 7）
│   │   ├── auction/    # Auction, AuctionRule, AuctionService, AuctionController, statemachine
│   │   ├── bid/        # BidRecord, BidService
│   │   └── order/      # Order, OrderService, OrderController, statemachine
│   ├── ws/             # HandshakeInterceptor, ChannelInterceptor, BidController(STOMP), WsBroadcastListener
│   ├── scheduler/      # AuctionStart/Extend/OrderTimeout/Archive
│   ├── error/          # ErrorCode enum, BusinessException, GlobalExceptionHandler
│   ├── util/           # JwtUtil, DebounceKeyUtil
│   └── rate/           # RateLimiterService
├── src/main/resources/
│   ├── application.yml
│   ├── application-{api,ws,ws-node1,ws-node2}.yml
│   ├── logback-spring.xml
│   └── db/migration/   # V1~V5 SQL migrations
└── src/test/java/com/auction/  # 单元 + 集成测试
```

### 前端 `auction-frontend/`

```
auction-frontend/
├── package.json
├── vite.config.ts
├── tsconfig.json
├── public/livestream/demo.mp4
└── src/
    ├── main.tsx
    ├── api/            # axios 封装
    ├── ws/             # stompClient, AuctionRoomConnection
    ├── pages/
    │   ├── h5/         # LiveRoomPage, BiddingPanel, RankingPanel, CountdownTimer, PaymentPage, MyOrdersPage
    │   └── admin/      # Dashboard, AuctionCreate, AuctionManage, OrderManage
    ├── store/          # auctionStore, walletStore, userStore (Zustand)
    ├── components/feedback/  # LeadingToast, OutbidToast, ExtendBanner, SoldConfetti（评分亮点）
    ├── audio/          # AudioManager (Howler)
    ├── hooks/          # useCountdown (rAF), useVisibilityRealign, useAuctionRoom
    └── types/
```

### 根目录

```
live_auction/
├── docker-compose.yml          # 编排 backend + frontend + MySQL + Redis + nginx
├── auction-backend/
├── auction-frontend/
├── k6/                         # 压测脚本
│   ├── bid-load-test.js
│   └── ws-load-test.js
└── docs/superpowers/
    ├── specs/2026-06-01-live-auction-design.md
    └── plans/2026-06-01-live-auction-plan.md  ← 本文件
```

---

## Phase 0: 基础设施（Foundation）

> 目标：可启动的 Spring Boot 项目骨架 + 数据库 schema + Docker Compose 环境。预计 2 天。

---

### Task 0.1: 项目骨架与构建验证

**Files:**
- Create: `auction-backend/pom.xml`
- Create: `auction-backend/src/main/java/com/auction/AuctionApplication.java`
- Create: `auction-backend/src/main/resources/application.yml`
- Create: `auction-backend/Dockerfile`
- Create: `auction-backend/.gitignore`

**参考:** 设计文档 §4 技术栈

- [ ] **Step 1: 创建 `pom.xml`**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-parent</artifactId>
        <version>3.2.5</version>
    </parent>
    <groupId>com.auction</groupId>
    <artifactId>auction-backend</artifactId>
    <version>1.0.0</version>
    <properties>
        <java.version>17</java.version>
        <redisson.version>3.27.2</redisson.version>
    </properties>
    <dependencies>
        <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-web</artifactId></dependency>
        <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-websocket</artifactId></dependency>
        <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-data-jpa</artifactId></dependency>
        <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-validation</artifactId></dependency>
        <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-actuator</artifactId></dependency>
        <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-security</artifactId></dependency>
        <dependency><groupId>org.springframework.statemachine</groupId><artifactId>spring-statemachine-core</artifactId><version>4.0.0</version></dependency>
        <dependency><groupId>com.mysql</groupId><artifactId>mysql-connector-j</artifactId></dependency>
        <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-core</artifactId></dependency>
        <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-mysql</artifactId></dependency>
        <dependency><groupId>org.redisson</groupId><artifactId>redisson-spring-boot-starter</artifactId><version>${redisson.version}</version></dependency>
        <dependency><groupId>io.jsonwebtoken</groupId><artifactId>jjwt-api</artifactId><version>0.12.5</version></dependency>
        <dependency><groupId>io.jsonwebtoken</groupId><artifactId>jjwt-impl</artifactId><version>0.12.5</version><scope>runtime</scope></dependency>
        <dependency><groupId>io.jsonwebtoken</groupId><artifactId>jjwt-jackson</artifactId><version>0.12.5</version><scope>runtime</scope></dependency>
        <dependency><groupId>net.logstash.logback</groupId><artifactId>logstash-logback-encoder</artifactId><version>7.4</version></dependency>
        <dependency><groupId>io.micrometer</groupId><artifactId>micrometer-registry-prometheus</artifactId></dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.testcontainers</groupId>
            <artifactId>mysql</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>com.redis</groupId>
            <artifactId>testcontainers-redis</artifactId>
            <version>2.2.2</version>
            <scope>test</scope>
        </dependency>
    </dependencies>
    <build>
        <plugins>
            <plugin>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId>
            </plugin>
        </plugins>
    </build>
</project>
```

- [ ] **Step 2: 创建 `AuctionApplication.java`**

```java
package com.auction;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableAsync
public class AuctionApplication {
    public static void main(String[] args) {
        SpringApplication.run(AuctionApplication.class, args);
    }
}
```

- [ ] **Step 3: 创建 `application.yml`**

```yaml
spring:
  application:
    name: auction
  profiles:
    active: api
  datasource:
    url: jdbc:mysql://localhost:3306/auction?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true
    username: root
    password: root
  jpa:
    hibernate:
      ddl-auto: validate
    properties:
      hibernate.dialect: org.hibernate.dialect.MySQLDialect
  flyway:
    enabled: true
    locations: classpath:db/migration

server:
  port: 8080

redisson:
  address: redis://localhost:6379

management:
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
```

- [ ] **Step 4: 创建 `Dockerfile`**

```dockerfile
FROM eclipse-temurin:17-jdk-alpine AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN ./mvnw package -DskipTests

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=build /app/target/auction-backend-1.0.0.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
```

- [ ] **Step 5: 本地编译**

Run: `cd auction-backend && mvn clean compile -DskipTests`
Expected: `BUILD SUCCESS`

- [ ] **Step 6: Commit**

```bash
git add auction-backend/
git commit -m "feat(0.1): scaffold Spring Boot project with all required dependencies"
```

---

### Task 0.2: Docker Compose 环境

**Files:**
- Create: `docker-compose.yml`
- Create: `auction-backend/.env`

**参考:** 设计文档 §3.2 部署拓扑

- [ ] **Step 1: 创建 `docker-compose.yml`**

```yaml
version: '3.8'

services:
  mysql:
    image: mysql:8.0
    environment:
      MYSQL_ROOT_PASSWORD: root
      MYSQL_DATABASE: auction
    ports: ["3306:3306"]
    volumes:
      - mysql-data:/var/lib/mysql
    healthcheck:
      test: ["CMD", "mysqladmin", "ping", "-h", "localhost"]
      interval: 5s
      timeout: 3s
      retries: 10

  redis:
    image: redis:7-alpine
    command: redis-server --appendonly yes
    ports: ["6379:6379"]
    volumes:
      - redis-data:/data
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
      interval: 5s
      timeout: 3s
      retries: 10

  auction-api:
    build: ./auction-backend
    profiles: ["full"]
    environment:
      SPRING_PROFILES_ACTIVE: api
    depends_on:
      mysql: { condition: service_healthy }
      redis: { condition: service_healthy }
    ports: ["8080:8080"]

  ws-node1:
    build: ./auction-backend
    profiles: ["full"]
    environment:
      SPRING_PROFILES_ACTIVE: ws,ws-node1
    depends_on:
      mysql: { condition: service_healthy }
      redis: { condition: service_healthy }
    ports: ["8081:8080"]

  ws-node2:
    build: ./auction-backend
    profiles: ["full"]
    environment:
      SPRING_PROFILES_ACTIVE: ws,ws-node2
    depends_on:
      mysql: { condition: service_healthy }
      redis: { condition: service_healthy }
    ports: ["8082:8080"]

  nginx:
    image: nginx:alpine
    profiles: ["full"]
    ports: ["80:80"]
    volumes:
      - ./docker/nginx.conf:/etc/nginx/nginx.conf:ro
    depends_on:
      - auction-api
      - ws-node1
      - ws-node2

volumes:
  mysql-data:
  redis-data:
```

- [ ] **Step 2: 启动 MySQL + Redis**

Run: `docker compose up -d mysql redis`
Expected: 两容器状态 healthy

- [ ] **Step 3: 验证连接**

Run: `docker compose exec mysql mysql -uroot -proot -e "SELECT 1"`
Expected: `1`

Run: `docker compose exec redis redis-cli ping`
Expected: `PONG`

- [ ] **Step 4: Commit**

```bash
git add docker-compose.yml
git commit -m "feat(0.2): docker-compose with MySQL, Redis, 2 ws-gateway nodes, api, nginx"
```

---

### Task 0.3: 数据库迁移（Flyway V1-V5）

**Files:**
- Create: `auction-backend/src/main/resources/db/migration/V1__init_user.sql`
- Create: `auction-backend/src/main/resources/db/migration/V2__init_wallet.sql`
- Create: `auction-backend/src/main/resources/db/migration/V3__init_auction.sql`
- Create: `auction-backend/src/main/resources/db/migration/V4__init_bid.sql`
- Create: `auction-backend/src/main/resources/db/migration/V5__init_order.sql`

**参考:** 设计文档 §5.2 完整 schema

- [ ] **Step 1: 创建 `V1__init_user.sql`**

（完整 SQL 见设计文档 §5.2.1）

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

- [ ] **Step 2: 创建 `V2__init_wallet.sql`**

（完整 SQL 见设计文档 §5.2.2-3，含 `wallet` 和 `wallet_transaction` 两表）

- [ ] **Step 3: 创建 `V3__init_auction.sql`**

（完整 SQL 见设计文档 §5.2.4-5，含 `auction` 和 `auction_rule` 两表）

- [ ] **Step 4: 创建 `V4__init_bid.sql`**

（完整 SQL 见设计文档 §5.2.6，含分区定义）

- [ ] **Step 5: 创建 `V5__init_order.sql`**

（完整 SQL 见设计文档 §5.2.7）

- [ ] **Step 6: 启动应用触发 Flyway**

Run: `cd auction-backend && SPRING_PROFILES_ACTIVE=api mvn spring-boot:run`
Expected: 控制台看到 `Successfully applied 5 migrations`

- [ ] **Step 7: 验证表已创建**

Run: `docker compose exec mysql mysql -uroot -proot auction -e "SHOW TABLES"`
Expected: `user`, `wallet`, `wallet_transaction`, `auction`, `auction_rule`, `bid_record`, `order_tbl`, `flyway_schema_history`

- [ ] **Step 8: Commit**

```bash
git add auction-backend/src/main/resources/db/migration/
git commit -m "feat(0.3): flyway migrations V1-V5 with all 9 tables per design §5.2"
```

---

### Task 0.4: JPA 实体与仓库

**Files:**
- Create: `auction-backend/src/main/java/com/auction/domain/user/User.java`
- Create: `auction-backend/src/main/java/com/auction/domain/user/UserRepository.java`
- Create: `auction-backend/src/main/java/com/auction/domain/wallet/Wallet.java`
- Create: `auction-backend/src/main/java/com/auction/domain/wallet/WalletTransaction.java`
- Create: `auction-backend/src/main/java/com/auction/domain/wallet/WalletRepository.java`
- Create: `auction-backend/src/main/java/com/auction/domain/wallet/WalletTransactionRepository.java`
- Create: `auction-backend/src/main/java/com/auction/domain/auction/Auction.java`
- Create: `auction-backend/src/main/java/com/auction/domain/auction/AuctionRule.java`
- Create: `auction-backend/src/main/java/com/auction/domain/auction/AuctionRepository.java`
- Create: `auction-backend/src/main/java/com/auction/domain/bid/BidRecord.java`
- Create: `auction-backend/src/main/java/com/auction/domain/bid/BidRepository.java`
- Create: `auction-backend/src/main/java/com/auction/domain/order/Order.java`
- Create: `auction-backend/src/main/java/com/auction/domain/order/OrderRepository.java`
- Test: `auction-backend/src/test/java/com/auction/domain/UserRepositoryTest.java`

**参考:** 设计文档 §5.2（schema 字段映射到 entity）

- [ ] **Step 1: 写 UserRepository 测试**

```java
@DataJpaTest
@AutoConfigureTestDatabase(replace = Replace.NONE)
@Testcontainers
@Import(TestcontainersConfig.class)
class UserRepositoryTest {
    @Autowired UserRepository userRepository;

    @Test
    void save_and_find_by_phone() {
        User u = new User();
        u.setPhone("13800138000");
        u.setNickname("测试");
        userRepository.save(u);

        Optional<User> found = userRepository.findByPhone("13800138000");
        assertThat(found).isPresent();
        assertThat(found.get().getRole()).isEqualTo(User.Role.BIDDER);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn test -Dtest=UserRepositoryTest`
Expected: FAIL（User 类不存在）

- [ ] **Step 3: 创建 User 实体**

```java
package com.auction.domain.user;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "user")
public class User {
    public enum Role { HOST, BIDDER, ADMIN }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true) private String phone;
    @Column(nullable = false) private String nickname;
    private String avatar;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Role role = Role.BIDDER;
    @Column(name = "created_at", insertable = false, updatable = false) private Instant createdAt;
    @Column(name = "updated_at", insertable = false, updatable = false) private Instant updatedAt;

    // getters / setters 省略（用 Lombok @Data 简化）
}
```

- [ ] **Step 4: 创建 UserRepository**

```java
package com.auction.domain.user;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByPhone(String phone);
}
```

- [ ] **Step 5: 同样模式创建 Wallet, WalletTransaction, Auction, AuctionRule, BidRecord, Order 实体 + 仓库**

- [ ] **Step 6: 运行测试确认通过**

Run: `mvn test -Dtest=UserRepositoryTest`
Expected: PASS

- [ ] **Step 7: Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/
git commit -m "feat(0.4): JPA entities and repositories for all 9 tables"
```

---

### Task 0.5: 错误码体系 + 全局异常处理

**Files:**
- Create: `auction-backend/src/main/java/com/auction/error/ErrorCode.java`
- Create: `auction-backend/src/main/java/com/auction/error/BusinessException.java`
- Create: `auction-backend/src/main/java/com/auction/error/GlobalExceptionHandler.java`
- Create: `auction-backend/src/main/java/com/auction/error/ApiResponse.java`
- Test: `auction-backend/src/test/java/com/auction/error/ErrorCodeTest.java`

**参考:** 设计文档 §9 错误码字典

- [ ] **Step 1: 写错误码测试**

```java
class ErrorCodeTest {
    @Test
    void error_codes_match_design() {
        assertThat(ErrorCode.BID_TOO_LOW.getCode()).isEqualTo(40001);
        assertThat(ErrorCode.BID_DEBOUNCED.getCode()).isEqualTo(40002);
        assertThat(ErrorCode.WALLET_INSUFFICIENT.getCode()).isEqualTo(40301);
        assertThat(ErrorCode.JWT_MISSING.getCode()).isEqualTo(41001);
        assertThat(ErrorCode.RATE_LIMIT.getCode()).isEqualTo(42901);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn test -Dtest=ErrorCodeTest`
Expected: FAIL（ErrorCode 不存在）

- [ ] **Step 3: 创建 ErrorCode enum**

```java
package com.auction.error;

import lombok.Getter;

@Getter
public enum ErrorCode {
    OK(0, "成功", 200),

    PARAM_MISSING(10001, "参数缺失", 400),
    PARAM_INVALID(10002, "参数格式错", 400),

    BID_TOO_LOW(40001, "出价必须高于当前价", 400),
    BID_DEBOUNCED(40002, "手太快了，休息一下", 429),
    AUCTION_NOT_ACTIVE(40003, "拍卖未开始", 409),
    AUCTION_ENDED(40004, "拍卖已结束", 409),
    PRICE_OVER_MAX(40005, "超过封顶价", 400),

    WALLET_INSUFFICIENT(40301, "余额不足", 403),
    FORBIDDEN(40302, "越权操作", 403),

    ORDER_NOT_FOUND(40401, "订单不存在", 404),
    AUCTION_NOT_FOUND(40402, "拍卖不存在", 404),

    JWT_MISSING(41001, "JWT 缺失或过期", 401),
    JWT_INVALID(41002, "JWT 签名错", 401),
    WS_AUTH_FAILED(41003, "WS 鉴权失败", 401),

    RATE_LIMIT(42901, "系统拥挤", 429),
    USER_RATE_LIMIT(42902, "用户限流", 429),
    IP_RATE_LIMIT(42903, "IP 限流", 429),

    INTERNAL(50001, "系统繁忙", 500),
    REDIS_DOWN(50002, "Redis 不可用", 503),
    MYSQL_DOWN(50003, "MySQL 不可用", 503),
    LOCK_TIMEOUT(50004, "锁超时", 504);

    private final int code;
    private final String message;
    private final int httpStatus;

    ErrorCode(int code, String message, int httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }
}
```

- [ ] **Step 4: 创建 BusinessException + GlobalExceptionHandler + ApiResponse**

```java
public class BusinessException extends RuntimeException {
    private final ErrorCode errorCode;
    public BusinessException(ErrorCode code) { super(code.getMessage()); this.errorCode = code; }
    public BusinessException(ErrorCode code, String message) { super(message); this.errorCode = code; }
    public ErrorCode getErrorCode() { return errorCode; }
}
```

```java
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Object>> handle(BusinessException e) {
        ErrorCode ec = e.getErrorCode();
        return ResponseEntity.status(ec.getHttpStatus())
            .body(ApiResponse.error(ec.getCode(), e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Object>> handleValidation(MethodArgumentNotValidException e) {
        return ResponseEntity.badRequest()
            .body(ApiResponse.error(ErrorCode.PARAM_INVALID.getCode(), e.getBindingResult().toString()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Object>> handleAny(Exception e) {
        log.error("Unexpected error", e);
        return ResponseEntity.status(500)
            .body(ApiResponse.error(ErrorCode.INTERNAL.getCode(), "系统繁忙"));
    }
}
```

```java
public record ApiResponse<T>(int code, String message, T data) {
    public static <T> ApiResponse<T> ok(T data) { return new ApiResponse<>(0, "成功", data); }
    public static <T> ApiResponse<T> error(int code, String message) { return new ApiResponse<>(code, message, null); }
}
```

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn test -Dtest=ErrorCodeTest`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git add auction-backend/src/main/java/com/auction/error/
git commit -m "feat(0.5): error code enum (22 codes) per design §9, global exception handler"
```

---

### Task 0.6: JWT 工具与 Security 配置

**Files:**
- Create: `auction-backend/src/main/java/com/auction/util/JwtUtil.java`
- Create: `auction-backend/src/main/java/com/auction/config/SecurityConfig.java`
- Test: `auction-backend/src/test/java/com/auction/util/JwtUtilTest.java`

**参考:** 设计文档 §7.1 WS 鉴权契约（JWT 用于 STOMP CONNECT 头）

- [ ] **Step 1: 写 JwtUtil 测试**

```java
class JwtUtilTest {
    private JwtUtil jwt = new JwtUtil("test-secret-key-must-be-long-enough-32bytes", 86400);

    @Test
    void round_trip() {
        String token = jwt.generate(10001L, "BIDDER");
        JwtUtil.Claims claims = jwt.parse(token);
        assertThat(claims.userId()).isEqualTo(10001L);
        assertThat(claims.role()).isEqualTo("BIDDER");
    }

    @Test
    void invalid_token_throws() {
        assertThatThrownBy(() -> jwt.parse("not-a-jwt"))
            .isInstanceOf(JwtException.class);
    }
}
```

- [ ] **Step 2: 实现 JwtUtil**

```java
@Component
public class JwtUtil {
    private final SecretKey key;
    private final long ttlSeconds;

    public JwtUtil(@Value("${jwt.secret}") String secret, @Value("${jwt.ttl-seconds:86400}") long ttl) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttlSeconds = ttl;
    }

    public String generate(Long userId, String role) {
        return Jwts.builder()
            .subject(String.valueOf(userId))
            .claim("role", role)
            .issuedAt(new Date())
            .expiration(new Date(System.currentTimeMillis() + ttlSeconds * 1000))
            .signWith(key)
            .compact();
    }

    public Claims parse(String token) {
        Jws<io.jsonwebtoken.Claims> jws = Jwts.parser()
            .verifyWith(key)
            .build()
            .parseSignedClaims(token);
        io.jsonwebtoken.Claims c = jws.getPayload();
        return new Claims(Long.valueOf(c.getSubject()), (String) c.get("role"));
    }

    public record Claims(Long userId, String role) {}
}
```

- [ ] **Step 3: 创建 SecurityConfig（HTTP 放行，WS 单独鉴权）**

```java
@Configuration
@EnableWebSecurity
public class SecurityConfig {
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(c -> c.disable())
            .authorizeHttpRequests(a -> a.anyRequest().permitAll())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }
}
```

- [ ] **Step 4: 在 application.yml 加 JWT 配置**

```yaml
jwt:
  secret: change-me-in-production-this-must-be-at-least-32-bytes
  ttl-seconds: 86400
```

- [ ] **Step 5: 运行测试**

Run: `mvn test -Dtest=JwtUtilTest`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git add auction-backend/src/main/java/com/auction/util/ auction-backend/src/main/java/com/auction/config/SecurityConfig.java auction-backend/src/main/resources/application.yml
git commit -m "feat(0.6): JWT util for STOMP CONNECT auth (decision 4)"
```

---

## Phase 1: 后端核心（Backend Core）

> 目标：完成领域服务与状态机，REST API 全可用。预计 3 天。

---

### Task 1.1: UserService + 注册/登录 API

**Files:**
- Create: `auction-backend/src/main/java/com/auction/domain/user/UserService.java`
- Create: `auction-backend/src/main/java/com/auction/domain/user/UserController.java`
- Create: `auction-backend/src/main/java/com/auction/domain/user/dto/RegisterRequest.java`
- Create: `auction-backend/src/main/java/com/auction/domain/user/dto/LoginResponse.java`
- Test: `auction-backend/src/test/java/com/auction/domain/UserServiceTest.java`

**参考:** 设计文档 §3.3 用户模块

- [ ] **Step 1: 写 UserService 测试**

```java
class UserServiceTest {
    @Autowired UserService userService;
    @Autowired UserRepository userRepository;
    @Autowired WalletRepository walletRepository;

    @Test
    void register_creates_user_and_wallet() {
        LoginResponse resp = userService.register(new RegisterRequest("13900139000", "测试用户"));
        assertThat(resp.getUserId()).isNotNull();
        assertThat(resp.getToken()).isNotBlank();
        assertThat(walletRepository.findById(resp.getUserId())).isPresent();
    }

    @Test
    void register_duplicate_phone_throws() {
        userService.register(new RegisterRequest("13900139001", "甲"));
        assertThatThrownBy(() -> userService.register(new RegisterRequest("13900139001", "乙")))
            .isInstanceOf(BusinessException.class);
    }
}
```

- [ ] **Step 2: 实现 UserService**

```java
@Service
public class UserService {
    @Autowired UserRepository userRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired JwtUtil jwt;

    @Transactional
    public LoginResponse register(RegisterRequest req) {
        userRepository.findByPhone(req.getPhone()).ifPresent(u -> {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "手机号已注册");
        });
        User u = new User();
        u.setPhone(req.getPhone());
        u.setNickname(req.getNickname());
        u.setRole(User.Role.BIDDER);
        u = userRepository.save(u);

        // 同步创建 wallet
        Wallet w = new Wallet();
        w.setUserId(u.getId());
        w.setBalance(new BigDecimal("10000"));  // v1 模拟初始资金
        walletRepository.save(w);

        return new LoginResponse(u.getId(), jwt.generate(u.getId(), u.getRole().name()));
    }
}
```

- [ ] **Step 3: 创建 UserController + DTO**

```java
@RestController
@RequestMapping("/api/user")
public class UserController {
    @Autowired UserService userService;

    @PostMapping("/register")
    public ApiResponse<LoginResponse> register(@RequestBody @Valid RegisterRequest req) {
        return ApiResponse.ok(userService.register(req));
    }

    @GetMapping("/{id}")
    public ApiResponse<User> get(@PathVariable Long id) {
        return ApiResponse.ok(userService.getById(id));
    }
}
```

- [ ] **Step 4: 运行测试**

Run: `mvn test -Dtest=UserServiceTest`
Expected: PASS

- [ ] **Step 5: 端到端冒烟**

Run: `curl -X POST http://localhost:8080/api/user/register -H "Content-Type: application/json" -d '{"phone":"13900139000","nickname":"smoke"}'`
Expected: 返回 `{"code":0,"data":{"userId":1,"token":"..."}}`

- [ ] **Step 6: Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/user/
git commit -m "feat(1.1): UserService with register/login, auto-create wallet"
```

---

### Task 1.2: WalletService — 决策 7（模拟钱包，CAS 乐观锁）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/domain/wallet/WalletService.java`
- Test: `auction-backend/src/test/java/com/auction/domain/wallet/WalletServiceTest.java`

**参考:** 设计文档 §2 决策 7 + §8.1（freeze/unfreeze/deduct）

- [ ] **Step 1: 写并发 CAS 测试（H6 验证）**

```java
class WalletServiceTest {
    @Autowired WalletService walletService;
    @Autowired WalletRepository walletRepository;
    @Autowired UserRepository userRepository;

    @Test
    void concurrent_freeze_only_one_succeeds() throws Exception {
        // 准备：1 个用户，balance=100
        User u = userRepository.save(makeUser());
        Wallet w = new Wallet();
        w.setUserId(u.getId());
        w.setBalance(new BigDecimal("100"));
        walletRepository.save(w);

        // 100 个并发出价 100 元
        int N = 100;
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(N);
        AtomicInteger success = new AtomicInteger();
        for (int i = 0; i < N; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    walletService.freeze(u.getId(), new BigDecimal("100"), 999L);
                    success.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        done.await(10, TimeUnit.SECONDS);

        assertThat(success.get()).isEqualTo(1);
        Wallet after = walletRepository.findById(u.getId()).orElseThrow();
        assertThat(after.getBalance()).isEqualByComparingTo("0");
        assertThat(after.getFrozenBalance()).isEqualByComparingTo("100");
    }

    @Test
    void freeze_insufficient_balance_throws_40301() {
        User u = userRepository.save(makeUser());
        Wallet w = new Wallet();
        w.setUserId(u.getId());
        w.setBalance(new BigDecimal("50"));
        walletRepository.save(w);

        assertThatThrownBy(() -> walletService.freeze(u.getId(), new BigDecimal("100"), 1L))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode.code").isEqualTo(40301);
    }
}
```

- [ ] **Step 2: 实现 WalletService**

```java
@Service
public class WalletService {
    @Autowired WalletRepository walletRepository;
    @Autowired WalletTransactionRepository txRepository;

    @Transactional
    public void freeze(Long userId, BigDecimal amount, Long bidId) {
        int retries = 3;
        while (retries-- > 0) {
            Wallet w = walletRepository.findById(userId).orElseThrow();
            if (w.getBalance().compareTo(amount) < 0) {
                throw new BusinessException(ErrorCode.WALLET_INSUFFICIENT);
            }
            int updated = walletRepository.freeze(userId, amount, w.getVersion());
            if (updated == 1) {
                WalletTransaction tx = new WalletTransaction();
                tx.setUserId(userId);
                tx.setType(WalletTransaction.Type.BID_FREEZE);
                tx.setAmount(amount);
                tx.setRefBidId(bidId);
                txRepository.save(tx);
                return;
            }
            // CAS 失败，重试
        }
        throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
    }

    @Transactional
    public void unfreeze(Long userId, BigDecimal amount, Long bidId) {
        // 类似 freeze 的反向操作
        int retries = 3;
        while (retries-- > 0) {
            Wallet w = walletRepository.findById(userId).orElseThrow();
            int updated = walletRepository.unfreeze(userId, amount, w.getVersion());
            if (updated == 1) {
                WalletTransaction tx = new WalletTransaction();
                tx.setUserId(userId);
                tx.setType(WalletTransaction.Type.BID_UNFREEZE);
                tx.setAmount(amount);
                tx.setRefBidId(bidId);
                txRepository.save(tx);
                return;
            }
        }
        throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
    }

    @Transactional
    public void deduct(Long userId, BigDecimal amount, Long orderId) {
        // frozen_balance -= amount, balance 不变
        int retries = 3;
        while (retries-- > 0) {
            Wallet w = walletRepository.findById(userId).orElseThrow();
            int updated = walletRepository.deduct(userId, amount, w.getVersion());
            if (updated == 1) {
                WalletTransaction tx = new WalletTransaction();
                tx.setUserId(userId);
                tx.setType(WalletTransaction.Type.PAY_DEDUCT);
                tx.setAmount(amount);
                tx.setRefOrderId(orderId);
                txRepository.save(tx);
                return;
            }
        }
        throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
    }

    @Transactional
    public void unfreezeAll(Long auctionId, List<BidRecord> bids) {
        for (BidRecord b : bids) {
            unfreeze(b.getUserId(), b.getPrice(), b.getId());
        }
    }
}
```

- [ ] **Step 3: 在 WalletRepository 加原子更新方法**

```java
public interface WalletRepository extends JpaRepository<Wallet, Long> {
    @Modifying
    @Query("UPDATE Wallet w SET w.balance = w.balance - :amount, w.frozenBalance = w.frozenBalance + :amount, w.version = w.version + 1 " +
           "WHERE w.userId = :userId AND w.version = :version AND w.balance >= :amount")
    int freeze(@Param("userId") Long userId, @Param("amount") BigDecimal amount, @Param("version") int version);

    @Modifying
    @Query("UPDATE Wallet w SET w.balance = w.balance + :amount, w.frozenBalance = w.frozenBalance - :amount, w.version = w.version + 1 " +
           "WHERE w.userId = :userId AND w.version = :version AND w.frozenBalance >= :amount")
    int unfreeze(@Param("userId") Long userId, @Param("amount") BigDecimal amount, @Param("version") int version);

    @Modifying
    @Query("UPDATE Wallet w SET w.frozenBalance = w.frozenBalance - :amount, w.version = w.version + 1 " +
           "WHERE w.userId = :userId AND w.version = :version AND w.frozenBalance >= :amount")
    int deduct(@Param("userId") Long userId, @Param("amount") BigDecimal amount, @Param("version") int version);
}
```

- [ ] **Step 4: 运行测试**

Run: `mvn test -Dtest=WalletServiceTest`
Expected: PASS（特别是 `concurrent_freeze_only_one_succeeds` 验证 H6）

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/wallet/
git commit -m "feat(1.2): WalletService freeze/unfreeze/deduct with version CAS (decision 7, H6)"
```

---

### Task 1.3: AuctionService + 管理后台 API

**Files:**
- Create: `auction-backend/src/main/java/com/auction/domain/auction/AuctionService.java`
- Create: `auction-backend/src/main/java/com/auction/domain/auction/AuctionController.java`
- Create: `auction-backend/src/main/java/com/auction/domain/auction/dto/CreateAuctionRequest.java`
- Create: `auction-backend/src/main/java/com/auction/domain/auction/dto/AuctionResponse.java`
- Test: `auction-backend/src/test/java/com/auction/domain/auction/AuctionServiceTest.java`

**参考:** 设计文档 §3.3 商品/竞拍模块

- [ ] **Step 1: 写测试**

```java
class AuctionServiceTest {
    @Autowired AuctionService auctionService;
    @Autowired UserRepository userRepository;

    @Test
    void create_auction_with_rule() {
        User host = userRepository.save(makeUser(User.Role.HOST));
        AuctionResponse resp = auctionService.create(host.getId(), new CreateAuctionRequest(
            "限量版球鞋", "https://x.com/shoe.jpg", "介绍",
            new BigDecimal("0"), new BigDecimal("10"), new BigDecimal("10000"),
            true, 30, 300, LocalDateTime.now().plusMinutes(1)
        ));
        assertThat(resp.getId()).isNotNull();
        assertThat(resp.getStatus()).isEqualTo("PENDING");
    }

    @Test
    void modify_after_start_throws() {
        // ...
    }
}
```

- [ ] **Step 2: 实现 AuctionService + Controller**

（create / modify / cancel / get / list 5 个方法，约 80 行代码，参考设计文档 §3.3）

- [ ] **Step 3: 验证主播归属校验**

```java
@PreAuthorize 已移除（用 SecurityConfig 放行，service 内手校验）
```

```java
if (!auction.getSellerId().equals(currentUserId)) {
    throw new BusinessException(ErrorCode.FORBIDDEN);
}
```

- [ ] **Step 4: 冒烟测试**

Run: 
```bash
TOKEN=$(curl -s -X POST http://localhost:8080/api/user/register -H "Content-Type: application/json" -d '{"phone":"13900139010","nickname":"host1"}' | jq -r .data.token)
curl -X POST http://localhost:8080/api/admin/auction -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{"title":"t","startPrice":0,"increment":10,...}'
```
Expected: 200 + auction id

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/auction/
git commit -m "feat(1.3): AuctionService CRUD with role/ownership check"
```

---

### Task 1.4: AuctionStateMachine（5 状态 + 7 事件）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/domain/auction/statemachine/AuctionStateMachineConfig.java`
- Create: `auction-backend/src/main/java/com/auction/domain/auction/statemachine/AuctionEventListener.java`
- Test: `auction-backend/src/test/java/com/auction/domain/auction/AuctionStateMachineTest.java`

**参考:** 设计文档 §6.1

- [ ] **Step 1: 写状态机测试**

```java
class AuctionStateMachineTest {
    @Autowired AuctionStateMachineConfig.AuctionStateMachineService sm;
    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;

    @Test
    void pending_to_active_on_start() {
        Auction a = auctionRepository.save(makeAuction(Auction.Status.PENDING));
        sm.sendEvent(a.getId(), Auction.Event.START);
        Auction reloaded = auctionRepository.findById(a.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.ACTIVE);
    }

    @Test
    void active_to_ended_on_end_with_bid() {
        Auction a = auctionRepository.save(makeAuction(Auction.Status.ACTIVE));
        sm.sendEvent(a.getId(), Auction.Event.END);
        assertThat(auctionRepository.findById(a.getId()).get().getStatus())
            .isEqualTo(Auction.Status.ENDED);
    }
}
```

- [ ] **Step 2: 实现状态机（用 Spring StateMachine）**

```java
@Configuration
@EnableStateMachine
public class AuctionStateMachineConfig extends StateMachineConfigurerAdapter<Auction.Status, Auction.Event> {
    @Override
    public void configure(StateMachineStateConfigurer<Auction.Status, Auction.Event> s) throws Exception {
        s.withStates()
            .initial(Auction.Status.PENDING)
            .states(EnumSet.allOf(Auction.Status.class));
    }

    @Override
    public void configure(StateMachineTransitionConfigurer<Auction.Status, Auction.Event> t) throws Exception {
        t.withExternal()
            .source(PENDING).target(ACTIVE).event(START)
            .and().withExternal()
            .source(ACTIVE).target(ACTIVE).event(BID)
            .and().withExternal()
            .source(ACTIVE).target(ACTIVE).event(EXTEND)
            .and().withExternal()
            .source(ACTIVE).target(ENDED).event(END)
            .and().withExternal()
            .source(ACTIVE).target(UNSOLD).event(END).condition(ctx -> /* no bid */)
            // ... etc
            .and().withExternal()
            .source(ENDED).target(PENDING).event(RE_LIST);
    }

    @Service
    public static class AuctionStateMachineService {
        @Autowired StateMachineFactory<Auction.Status, Auction.Event> factory;
        @Autowired AuctionRepository auctionRepository;

        public void sendEvent(Long auctionId, Auction.Event event) {
            StateMachine<Auction.Status, Auction.Event> sm = factory.getStateMachine("auction-" + auctionId);
            sm.stop();
            Auction a = auctionRepository.findById(auctionId).orElseThrow();
            sm.getExtendedState().getVariables().put("auctionId", auctionId);
            sm.getExtendedState().getVariables().put("status", a.getStatus());
            sm.start();
            sm.sendEvent(org.springframework.messaging.support.MessageBuilder.withPayload(event).build());
            // 异步 / 同步等待 → 然后从 sm.getState().getId() 读新状态写回 DB
        }
    }
}
```

> 实现细节可能因 Spring StateMachine 4.0 API 调整。关键是保证：发事件 → 状态机转 → 新状态写回 DB → 触发 AuctionEventListener 副作用（建单 / 广播）。

- [ ] **Step 3: 写 AuctionEventListener 副作用处理**

```java
@Component
public class AuctionEventListener {
    @Autowired OrderService orderService;
    @Autowired SimpMessagingTemplate stomp;

    @EventListener
    public void onEnded(AuctionEndedEvent e) {
        orderService.createOnAuctionEnd(e.getAuctionId());
        stomp.convertAndSend("/topic/auction/" + e.getAuctionId(), new FinishedMessage(...));
    }

    @EventListener
    public void onCancelled(AuctionCancelledEvent e) {
        // 解冻 + 广播 CANCELLED
    }

    @EventListener
    public void onReListed(AuctionReListedEvent e) {
        // 清 Redis + 广播 RE_LISTED
    }
}
```

- [ ] **Step 4: 运行测试**

Run: `mvn test -Dtest=AuctionStateMachineTest`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/auction/statemachine/
git commit -m "feat(1.4): AuctionStateMachine 5 states + 7 events per design §6.1"
```

---

### Task 1.5: OrderStateMachine（5 状态 + 3 事件）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/domain/order/statemachine/OrderStateMachineConfig.java`
- Create: `auction-backend/src/main/java/com/auction/domain/order/statemachine/OrderEventListener.java`
- Test: `auction-backend/src/test/java/com/auction/domain/order/OrderStateMachineTest.java`

**参考:** 设计文档 §6.2

- [ ] **Step 1: 写测试**

```java
class OrderStateMachineTest {
    @Test
    void pending_to_paid_on_pay() {
        Order o = orderRepository.save(makeOrder(Order.Status.PENDING));
        sm.sendEvent(o.getId(), Order.Event.PAY);
        assertThat(orderRepository.findById(o.getId()).get().getStatus())
            .isIn(Order.Status.PAID, Order.Status.CLOSED);
    }

    @Test
    void pending_to_timeout_fires_relist() {
        Order o = orderRepository.save(makeOrder(Order.Status.PENDING));
        sm.sendEvent(o.getId(), Order.Event.TIMEOUT);
        // 验证 AuctionReListEvent 被发布
    }
}
```

- [ ] **Step 2: 实现 OrderStateMachine**

（类似 1.4 但更简单，4 状态：PENDING/PAID/CLOSED/TIMEOUT + REFUNDED 预留 v2；3 事件：PAY/TIMEOUT + 隐式 CREATE）

- [ ] **Step 3: 写 OrderEventListener**

```java
@Component
public class OrderEventListener {
    @Autowired ApplicationEventPublisher publisher;
    @Autowired WalletService walletService;

    @EventListener
    public void onPaid(OrderPaidEvent e) {
        walletService.deduct(e.getBuyerId(), e.getAmount(), e.getOrderId());
        // 转 CLOSED
        sm.sendEvent(e.getOrderId(), Order.Event.CLOSE);
    }

    @EventListener
    public void onTimeout(OrderTimeoutEvent e) {
        publisher.publishEvent(new AuctionReListEvent(e.getAuctionId()));
    }
}
```

- [ ] **Step 4: 运行测试**

Run: `mvn test -Dtest=OrderStateMachineTest`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/order/statemachine/
git commit -m "feat(1.5): OrderStateMachine 4 states + 3 events per design §6.2"
```

---

## Phase 2: 实时通信（Real-time）

> 目标：WebSocket 鉴权、BID handler（核心）、2 节点 Pub/Sub 桥接、限流。预计 4 天。

---

### Task 2.1: WebSocket STOMP 配置 + HandshakeInterceptor（决策 4）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/config/WebSocketConfig.java`
- Create: `auction-backend/src/main/java/com/auction/ws/WebSocketAuthInterceptor.java`
- Test: `auction-backend/src/test/java/com/auction/ws/WebSocketAuthInterceptorTest.java`

**参考:** 设计文档 §7.1

- [ ] **Step 1: 写拦截器测试**

```java
class WebSocketAuthInterceptorTest {
    @Autowired JwtUtil jwt;
    @Autowired WebSocketAuthInterceptor interceptor;

    @Test
    void valid_jwt_injects_user_id() {
        String token = jwt.generate(10001L, "BIDDER");
        Map<String, Object> attrs = new HashMap<>();
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.addNativeHeader("Authorization", "Bearer " + token);

        interceptor.beforeHandshake(request, response, wsHandler, attrs);

        assertThat(attrs.get("userId")).isEqualTo(10001L);
    }

    @Test
    void missing_jwt_rejects_handshake() {
        // 验证返回 false 或抛异常
    }
}
```

- [ ] **Step 2: 实现 HandshakeInterceptor**

```java
@Component
public class WebSocketAuthInterceptor implements HandshakeInterceptor {
    @Autowired JwtUtil jwt;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                    WebSocketHandler wsHandler, Map<String, Object> attributes) {
        // 从 query string 或 header 拿 token
        String token = extractToken(request);
        if (token == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        try {
            JwtUtil.Claims c = jwt.parse(token);
            attributes.put("userId", c.userId());
            attributes.put("role", c.role());
            return true;
        } catch (JwtException e) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    private String extractToken(ServerHttpRequest req) {
        // 1. 从 Authorization header
        List<String> auths = req.getHeaders().get("Authorization");
        if (auths != null && !auths.isEmpty()) {
            return auths.get(0).replace("Bearer ", "");
        }
        // 2. 从 query string ?token=...
        URI uri = req.getURI();
        String query = uri.getQuery();
        if (query != null) {
            for (String kv : query.split("&")) {
                if (kv.startsWith("token=")) return kv.substring(6);
            }
        }
        return null;
    }
}
```

- [ ] **Step 3: 实现 WebSocketConfig**

```java
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {
    @Autowired WebSocketAuthInterceptor authInterceptor;

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws/auction")
            .addInterceptors(authInterceptor)
            .setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new UserIdChannelInterceptor());
    }
}
```

- [ ] **Step 4: 运行测试**

Run: `mvn test -Dtest=WebSocketAuthInterceptorTest`
Expected: PASS

- [ ] **Step 5: 端到端 WebSocket 连接测试**

Run: 用 `wscat` 或测试客户端连接 `/ws/auction?token=...`
Expected: 握手成功，userId 注入

- [ ] **Step 6: Commit**

```bash
git add auction-backend/src/main/java/com/auction/ws/ auction-backend/src/main/java/com/auction/config/WebSocketConfig.java
git commit -m "feat(2.1): WebSocket STOMP + HandshakeInterceptor (decision 4)"
```

---

### Task 2.2: ChannelInterceptor 注入 userId 到 session

**Files:**
- Create: `auction-backend/src/main/java/com/auction/ws/UserIdChannelInterceptor.java`
- Test: `auction-backend/src/test/java/com/auction/ws/UserIdChannelInterceptorTest.java`

**参考:** 设计文档 §7.1 + §8.1（userId 不从消息体拿）

- [ ] **Step 1: 写测试**

```java
class UserIdChannelInterceptorTest {
    @Test
    void injects_user_id_from_session_into_message() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setSessionAttributes(Map.of("userId", 10001L));
        accessor.setLeaveMutable(true);

        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        UserIdChannelInterceptor interceptor = new UserIdChannelInterceptor();
        Message<?> result = interceptor.preSend(msg, mock(MessageChannel.class));

        StompHeaderAccessor out = StompHeaderAccessor.wrap(result);
        assertThat(out.getSessionAttributes().get("userId")).isEqualTo(10001L);
    }
}
```

- [ ] **Step 2: 实现 UserIdChannelInterceptor**

```java
public class UserIdChannelInterceptor implements ChannelInterceptor {
    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
        if (StompCommand.SEND.equals(accessor.getCommand())) {
            Map<String, Object> attrs = accessor.getSessionAttributes();
            if (attrs != null && attrs.get("userId") != null) {
                // userId 在 session 里，Controller 通过 @Header("simpUser") 或 Principal 拿
                accessor.setUser(() -> String.valueOf(attrs.get("userId")));
            }
        }
        return message;
    }
}
```

- [ ] **Step 3: 运行测试**

Run: `mvn test -Dtest=UserIdChannelInterceptorTest`
Expected: PASS

- [ ] **Step 4: Commit**

```bash
git add auction-backend/src/main/java/com/auction/ws/UserIdChannelInterceptor.java
git commit -m "feat(2.2): ChannelInterceptor injects userId from session into Principal"
```

---

### Task 2.3: BID handler 核心流程（决策 3 同步触发，决策 6 previousLeaderId）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/ws/BidController.java`
- Create: `auction-backend/src/main/java/com/auction/ws/dto/BidMessage.java`
- Create: `auction-backend/src/main/java/com/auction/ws/dto/BidBroadcast.java`
- Create: `auction-backend/src/main/java/com/auction/domain/bid/BidService.java`
- Create: `auction-backend/src/main/java/com/auction/util/DebounceKeyUtil.java`
- Test: `auction-backend/src/test/java/com/auction/ws/BidControllerIntegrationTest.java`

**参考:** 设计文档 §8.1 完整流程（最重要）

- [ ] **Step 1: 写集成测试（H6 + 决策 3）**

```java
@SpringBootTest
@AutoConfigureMockMvc
class BidControllerIntegrationTest {
    @Autowired BidController bidController;
    @Autowired UserRepository userRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired WalletService walletService;
    @Autowired RedissonClient redisson;

    @Test
    void successful_bid_writes_record_and_broadcasts() {
        // 准备 ACTIVE 拍卖 + bidder
        User bidder = userRepository.save(makeUserWithBalance(1000));
        Auction auction = auctionRepository.save(makeActiveAuction("0", "10"));

        BidMessage msg = new BidMessage();
        msg.setAuctionId(auction.getId());
        msg.setPrice(new BigDecimal("10"));

        // 模拟 STOMP message
        Map<String, Object> session = Map.of("userId", bidder.getId());
        StompHeaderAccessor accessor = mock(StompHeaderAccessor.class);
        when(accessor.getSessionAttributes()).thenReturn(session);
        Principal principal = () -> String.valueOf(bidder.getId());

        // 执行
        BidResponse resp = bidController.bid(auction.getId(), msg, principal);

        // 验证
        assertThat(resp.getCode()).isEqualTo(0);
        assertThat(resp.getCurrentPrice()).isEqualByComparingTo("10");
        // bid_record 已写
        // wallet frozen 90
    }

    @Test
    void debounce_returns_40002() {
        // 同 2 秒内第二次出价
    }

    @Test
    void t_9_5s_triggers_extend() {
        // 决策 3 验证：endTime = now + 9.5s 时出价 → endTime += 30
    }
}
```

- [ ] **Step 2: 实现 BidService（核心）**

```java
@Service
public class BidService {
    @Autowired BidRepository bidRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;
    @Autowired WalletService walletService;
    @Autowired RedissonClient redisson;
    @Autowired StringRedisTemplate redis;
    @Autowired ApplicationEventPublisher eventPublisher;

    @Transactional
    public BidResult bid(Long auctionId, Long userId, BigDecimal price) {
        // 1. 防抖
        String debounceKey = "bid:" + userId + ":" + auctionId + ":last";
        Boolean set = redis.opsForValue().setIfAbsent(debounceKey, "1", Duration.ofSeconds(2));
        if (Boolean.FALSE.equals(set)) {
            throw new BusinessException(ErrorCode.BID_DEBOUNCED);
        }

        // 2. 状态检查
        String status = redis.opsForValue().get("auction:" + auctionId + ":status");
        if (!"ACTIVE".equals(status)) {
            throw new BusinessException(ErrorCode.AUCTION_NOT_ACTIVE);
        }

        // 3. 分布式锁
        RLock lock = redisson.getLock("lock:auction:" + auctionId + ":bid");
        try {
            if (!lock.tryLock(100, 5000, TimeUnit.MILLISECONDS)) {
                throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
            }
            try {
                // 4. 价格校验
                BigDecimal currentPrice = getCurrentPrice(auctionId);
                AuctionRule rule = ruleRepository.findByAuctionId(auctionId).orElseThrow();
                if (price.compareTo(currentPrice) <= 0) {
                    throw new BusinessException(ErrorCode.BID_TOO_LOW, "minBidPrice=" + currentPrice.add(rule.getIncrement()));
                }
                if (rule.getMaxPrice() != null && price.compareTo(rule.getMaxPrice()) >= 0) {
                    // HIT_MAX：转 ENDED + 建单
                    return handleHitMax(auctionId, userId, price, rule);
                }

                // 5. 钱包冻结
                walletService.freeze(userId, price, null);

                // 6. 写 bid_record
                BidRecord bid = new BidRecord();
                bid.setAuctionId(auctionId);
                bid.setUserId(userId);
                bid.setPrice(price);
                bid.setDebounceKey(DebounceKeyUtil.compute(auctionId, userId, System.currentTimeMillis()));
                bid = bidRepository.save(bid);

                // 7. Redis 更新
                String previousLeaderId = getPreviousLeaderId(auctionId);
                redis.opsForValue().set("auction:" + auctionId + ":current_price", price.toString());
                redis.opsForZSet().add("auction:" + auctionId + ":ranking", userId.toString(), price.doubleValue());
                redis.opsForZSet().add("auction:" + auctionId + ":online_users", userId.toString(), System.currentTimeMillis());

                // 8. 同步延时判断（决策 3）
                long now = System.currentTimeMillis();
                String endTimeStr = redis.opsForValue().get("auction:" + auctionId + ":end_time");
                long endTime = Long.parseLong(endTimeStr);
                long newEndTime = endTime;
                if (now + 10_000 >= endTime && rule.getAutoExtend()) {
                    newEndTime = endTime + rule.getExtendSeconds() * 1000L;
                    redis.opsForValue().set("auction:" + auctionId + ":end_time", String.valueOf(newEndTime));
                }

                // 9. 构造 BID 广播
                BidBroadcast broadcast = new BidBroadcast();
                broadcast.setBidId(bid.getId());
                broadcast.setUserId(userId);
                broadcast.setPrice(price);
                broadcast.setPreviousLeaderId(previousLeaderId);
                broadcast.setCurrentPrice(price);
                broadcast.setNewEndTimeMs(newEndTime);

                // 10. 同步广播（决策 3 路径）
                redisTemplate.convertAndSend("ws:auction:" + auctionId + ":events", broadcast);

                return BidResult.success(bid, broadcast);
            } finally {
                lock.unlock();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
        }
    }

    private String getPreviousLeaderId(Long auctionId) {
        Set<ZSetOperations.TypedTuple<String>> top = redis.opsForZSet()
            .reverseRangeWithScores("auction:" + auctionId + ":ranking", 0, 1);
        if (top != null && top.size() > 1) {
            // 第二名
            return top.iterator().next().getValue();
        }
        return null;
    }
}
```

- [ ] **Step 3: 实现 BidController（STOMP 入口）**

```java
@Controller
public class BidController {
    @Autowired BidService bidService;
    @Autowired SimpMessagingTemplate stomp;

    @MessageMapping("/auction/{auctionId}/bid")
    @SendToUser
    public BidResponse bid(@DestinationVariable Long auctionId, BidMessage msg, Principal principal) {
        Long userId = Long.valueOf(principal.getName());
        try {
            BidResult result = bidService.bid(auctionId, userId, msg.getPrice());
            return BidResponse.ok(result);
        } catch (BusinessException e) {
            return BidResponse.error(e.getErrorCode().getCode(), e.getMessage());
        }
    }
}
```

- [ ] **Step 4: 运行测试**

Run: `mvn test -Dtest=BidControllerIntegrationTest`
Expected: PASS（特别是 `t_9_5s_triggers_extend` 验证决策 3）

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/java/com/auction/ws/ auction-backend/src/main/java/com/auction/domain/bid/
git commit -m "feat(2.3): BID handler with sync extend (decision 3) + previousLeaderId (decision 6)"
```

---

### Task 2.4: Redis Pub/Sub 桥接 — 2 节点跨节点广播（决策 11）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/ws/WsBroadcastListener.java`
- Create: `auction-backend/src/main/java/com/auction/config/RedisMessageListenerConfig.java`
- Test: `auction-backend/src/test/java/com/auction/ws/WsBroadcastListenerTest.java`

**参考:** 设计文档 §7.3

- [ ] **Step 1: 写测试**

```java
class WsBroadcastListenerTest {
    @Autowired WsBroadcastListener listener;
    @Autowired SimpMessagingTemplate stomp;
    @MockBean SimpMessagingTemplate stompMock;

    @Test
    void redis_message_becomes_stomp_message() {
        Message<String> redisMsg = MessageBuilder.withPayload("{\"type\":\"BID\"}")
            .setHeader("__keyspace@0__:ws:auction:20001:events", "events")
            .build();

        // 调整：使用真实的 RedisMessageListenerContainer
        // 简化测试：直接调 listener.onMessage
        listener.onMessage(redisMsg);

        verify(stompMock).convertAndSend(eq("/topic/auction/20001"), any(Object.class));
    }
}
```

- [ ] **Step 2: 实现 WsBroadcastListener**

```java
@Component
public class WsBroadcastListener implements MessageListener {
    @Autowired SimpMessagingTemplate stomp;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel());
        // channel: ws:auction:20001:events
        String[] parts = channel.split(":");
        String auctionId = parts[2];
        String body = new String(message.getBody());
        stomp.convertAndSend("/topic/auction/" + auctionId, body);
    }
}
```

- [ ] **Step 3: 实现 RedisMessageListenerConfig**

```java
@Configuration
public class RedisMessageListenerConfig {
    @Autowired RedissonConnectionFactory redissonFactory;
    @Autowired WsBroadcastListener listener;

    @Bean
    public RedisMessageListenerContainer redisContainer() {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(redissonFactory);
        Topic topic = new PatternTopic("ws:auction:*:events");
        container.addMessageListener(listener, topic);
        return container;
    }
}
```

- [ ] **Step 4: 端到端 2 节点测试**

Run: 
```bash
# 启动 2 节点（compose scale）
docker compose up -d --scale ws-node1=1 --scale ws-node2=1
# bidder 1 连 ws-node1:8081, bidder 2 连 ws-node2:8082
# bidder 1 出价 → 验证 bidder 2 收到
```

Expected: 跨节点广播成功

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/java/com/auction/ws/WsBroadcastListener.java auction-backend/src/main/java/com/auction/config/RedisMessageListenerConfig.java
git commit -m "feat(2.4): Redis Pub/Sub bridge for 2-node WS cluster (decision 11)"
```

---

### Task 2.5: TIMER 周期性对时（决策 5）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/scheduler/TimerBroadcastScheduler.java`
- Create: `auction-backend/src/main/java/com/auction/ws/dto/TimerMessage.java`
- Test: `auction-backend/src/test/java/com/auction/scheduler/TimerBroadcastSchedulerTest.java`

**参考:** 设计文档 §7.2 TIMER + §10.2.2

- [ ] **Step 1: 写测试**

```java
class TimerBroadcastSchedulerTest {
    @Autowired TimerBroadcastScheduler scheduler;
    @MockBean StringRedisTemplate redis;
    @MockBean RedisTemplate<String, String> redisTemplate;

    @Test
    void broadcasts_endTimeMs_every_30_seconds() {
        when(redis.opsForZSet()).thenReturn(mock(ZSetOperations.class));
        Set<String> activeAuctions = Set.of("20001");
        when(redis.opsForZSet().range("auction:active", 0, -1)).thenReturn(activeAuctions);
        when(redis.opsForValue().get("auction:20001:end_time")).thenReturn("1717181130000");

        scheduler.broadcast();

        verify(redisTemplate).convertAndSend(eq("ws:auction:20001:events"), contains("endTimeMs"));
    }
}
```

- [ ] **Step 2: 实现 TimerBroadcastScheduler**

```java
@Component
public class TimerBroadcastScheduler {
    @Autowired StringRedisTemplate redis;
    @Autowired RedisTemplate<String, String> redisTemplate;

    @Scheduled(fixedRate = 30_000)  // 30 秒一次
    public void broadcast() {
        Set<String> active = redis.opsForZSet().range("auction:active", 0, -1);
        if (active == null) return;
        for (String auctionId : active) {
            String endTimeMs = redis.opsForValue().get("auction:" + auctionId + ":end_time");
            if (endTimeMs == null) continue;
            TimerMessage msg = new TimerMessage();
            msg.setType("TIMER");
            msg.setAuctionId(auctionId);
            msg.setServerNowMs(System.currentTimeMillis());
            msg.setData(Map.of("endTimeMs", Long.parseLong(endTimeMs)));
            redisTemplate.convertAndSend("ws:auction:" + auctionId + ":events", msg);
        }
    }
}
```

- [ ] **Step 3: 在 AuctionService.start() 把 ACTIVE 拍卖加入 ZSet**

```java
redis.opsForZSet().add("auction:active", auctionId.toString(), System.currentTimeMillis());
```

- [ ] **Step 4: 运行测试**

Run: `mvn test -Dtest=TimerBroadcastSchedulerTest`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/java/com/auction/scheduler/TimerBroadcastScheduler.java
git commit -m "feat(2.5): TIMER broadcast every 30s with endTimeMs (decision 5)"
```

---

### Task 2.6: 自动延时兜底（5 秒轮询）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/scheduler/AuctionExtendFallbackScheduler.java`
- Test: `auction-backend/src/test/java/com/auction/scheduler/AuctionExtendFallbackSchedulerTest.java`

**参考:** 设计文档 §8.2

- [ ] **Step 1: 写测试**

```java
class AuctionExtendFallbackSchedulerTest {
    @Test
    void forces_end_when_endTime_passed_and_no_recent_bid() {
        // 准备：ACTIVE 拍卖，endTime = now - 1s，last_bid = now - 10s
        // 执行 scheduler
        // 验证：auction.status = ENDED
    }
}
```

- [ ] **Step 2: 实现 AuctionExtendFallbackScheduler**

```java
@Component
public class AuctionExtendFallbackScheduler {
    @Autowired StringRedisTemplate redis;
    @Autowired AuctionService auctionService;

    @Scheduled(fixedRate = 5_000)
    public void check() {
        Set<String> active = redis.opsForZSet().range("auction:active", 0, -1);
        if (active == null) return;
        long now = System.currentTimeMillis();
        for (String auctionId : active) {
            String endTimeStr = redis.opsForValue().get("auction:" + auctionId + ":end_time");
            if (endTimeStr == null) continue;
            long endTime = Long.parseLong(endTimeStr);
            if (now < endTime) continue;  // 还在拍
            // endTime 已过，但 BID handler 没触发 END
            String lastBidStr = redis.opsForValue().get("auction:" + auctionId + ":last_bid_time");
            long lastBid = lastBidStr == null ? 0 : Long.parseLong(lastBidStr);
            if (lastBid > now - 5_000) continue;  // 5 秒内有人出价，让 BID handler 处理
            // 强制结束
            auctionService.endAuction(Long.valueOf(auctionId));
        }
    }
}
```

- [ ] **Step 3: 运行测试**

Run: `mvn test -Dtest=AuctionExtendFallbackSchedulerTest`
Expected: PASS

- [ ] **Step 4: Commit**

```bash
git add auction-backend/src/main/java/com/auction/scheduler/AuctionExtendFallbackScheduler.java
git commit -m "feat(2.6): 5s polling fallback for auto-extend per design §8.2"
```

---

### Task 2.7: 在线用户状态（ZADD + 定期清理）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/ws/OnlineUserService.java`
- Create: `auction-backend/src/main/java/com/auction/scheduler/OnlineUserCleanupScheduler.java`
- Test: `auction-backend/src/test/java/com/auction/ws/OnlineUserServiceTest.java`

**参考:** 设计文档 §7.4

- [ ] **Step 1: 写测试**

```java
class OnlineUserServiceTest {
    @Test
    void heartbeat_adds_user() { /* ... */ }
    @Test
    void cleanup_removes_users_with_score_older_than_30s() { /* ... */ }
}
```

- [ ] **Step 2: 实现 OnlineUserService + Cleanup**

- [ ] **Step 3: Commit**

```bash
git add auction-backend/src/main/java/com/auction/ws/OnlineUserService.java auction-backend/src/main/java/com/auction/scheduler/OnlineUserCleanupScheduler.java
git commit -m "feat(2.7): ZADD-based online status with 30s cleanup"
```

---

### Task 2.8: 限流（Redisson 令牌桶）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/rate/RateLimiterService.java`
- Create: `auction-backend/src/main/java/com/auction/error/RateLimitException.java`
- Modify: `auction-backend/src/main/java/com/auction/error/GlobalExceptionHandler.java`（加 429 处理）
- Test: `auction-backend/src/test/java/com/auction/rate/RateLimiterServiceTest.java`

**参考:** 设计文档 §7.5

- [ ] **Step 1: 写测试**

```java
class RateLimiterServiceTest {
    @Test
    void per_auction_1000_qps() {
        RateLimiterService svc = new RateLimiterService(redisson);
        // 1001 次连续调用 → 第 1001 次抛 RateLimitException
    }
}
```

- [ ] **Step 2: 实现 RateLimiterService**

```java
@Service
public class RateLimiterService {
    @Autowired RedissonClient redisson;

    public void checkAuctionQps(Long auctionId) {
        RRateLimiter limiter = redisson.getRateLimiter("rate:auction:" + auctionId);
        limiter.trySetRate(RateType.OVERALL, 1000, 1, RateIntervalUnit.SECONDS);
        if (!limiter.tryAcquire()) {
            throw new RateLimitException(ErrorCode.RATE_LIMIT, 1);
        }
    }

    public void checkUserQps(Long userId, Long auctionId) {
        RRateLimiter limiter = redisson.getRateLimiter("rate:user:" + userId + ":auction:" + auctionId);
        limiter.trySetRate(RateType.OVERALL, 1, 2, RateIntervalUnit.SECONDS);  // 2 秒 1 个
        if (!limiter.tryAcquire()) {
            throw new RateLimitException(ErrorCode.USER_RATE_LIMIT, 2);
        }
    }
}
```

- [ ] **Step 3: 在 GlobalExceptionHandler 加 429 响应 + Retry-After 头**

```java
@ExceptionHandler(RateLimitException.class)
public ResponseEntity<ApiResponse<Object>> handle(RateLimitException e) {
    return ResponseEntity.status(429)
        .header("Retry-After", String.valueOf(e.getRetryAfter()))
        .body(ApiResponse.error(e.getErrorCode().getCode(), e.getMessage()));
}
```

- [ ] **Step 4: 在 BidService.bid() 入口加限流检查**

```java
public BidResult bid(...) {
    rateLimiterService.checkAuctionQps(auctionId);
    rateLimiterService.checkUserQps(userId, auctionId);
    // ...
}
```

- [ ] **Step 5: 运行测试**

Run: `mvn test -Dtest=RateLimiterServiceTest`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git add auction-backend/src/main/java/com/auction/rate/ auction-backend/src/main/java/com/auction/error/
git commit -m "feat(2.8): Redisson token bucket rate limiter (per-auction + per-user)"
```

---

## Phase 3: 订单与支付（Order & Payment）

> 目标：竞拍结束 → 建单 → 模拟支付 → 超时重拍。预计 2 天。

---

### Task 3.1: 竞拍结束 → 订单创建（防重复建单）

**Files:**
- Modify: `auction-backend/src/main/java/com/auction/domain/order/OrderService.java`
- Test: `auction-backend/src/test/java/com/auction/domain/order/OrderServiceTest.java`

**参考:** 设计文档 §8.3

- [ ] **Step 1: 写并发建单测试**

```java
class OrderServiceTest {
    @Test
    void concurrent_create_only_one_succeeds() throws Exception {
        Long auctionId = ...;
        // 2 个并发线程都尝试 createOnAuctionEnd
        // 验证只有 1 个 order 被创建（UNIQUE 约束）
    }
}
```

- [ ] **Step 2: 实现 OrderService.createOnAuctionEnd**

```java
@Service
public class OrderService {
    @Autowired OrderRepository orderRepository;
    @Autowired BidRepository bidRepository;
    @Autowired RedissonClient redisson;

    @Transactional
    public Order createOnAuctionEnd(Long auctionId) {
        RLock lock = redisson.getLock("lock:auction:" + auctionId + ":create_order");
        try {
            if (!lock.tryLock(0, 5_000, TimeUnit.MILLISECONDS)) {
                throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
            }
            try {
                // 双重检查
                Optional<Order> existing = orderRepository.findByAuctionId(auctionId);
                if (existing.isPresent()) return existing.get();

                // 找赢家（ZREVRANGE ranking 0 0）
                Optional<BidRecord> winner = bidRepository.findTopByAuctionIdOrderByPriceDesc(auctionId);
                if (winner.isEmpty()) return null;  // 流拍

                Order o = new Order();
                o.setAuctionId(auctionId);
                o.setBuyerId(winner.get().getUserId());
                o.setFinalPrice(winner.get().getPrice());
                o.setStatus(Order.Status.PENDING);
                o.setPaymentMethod(Order.PaymentMethod.MOCK);
                try {
                    return orderRepository.save(o);
                } catch (DataIntegrityViolationException e) {
                    // UNIQUE 约束兜底
                    return orderRepository.findByAuctionId(auctionId).orElseThrow();
                }
            } finally {
                lock.unlock();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
        }
    }
}
```

- [ ] **Step 3: 在 OrderRepository 加 findByAuctionId**

```java
Optional<Order> findByAuctionId(Long auctionId);
```

- [ ] **Step 4: 运行测试**

Run: `mvn test -Dtest=OrderServiceTest`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/order/
git commit -m "feat(3.1): OrderService.createOnAuctionEnd with UNIQUE constraint + lock"
```

---

### Task 3.2: 模拟支付端点

**Files:**
- Modify: `auction-backend/src/main/java/com/auction/domain/order/OrderController.java`
- Modify: `auction-backend/src/main/java/com/auction/domain/order/OrderService.java`
- Test: `auction-backend/src/test/java/com/auction/domain/order/PayOrderTest.java`

**参考:** 设计文档 §8.4

- [ ] **Step 1: 写测试**

```java
class PayOrderTest {
    @Test
    void pay_succeeds_and_deducts_wallet() {
        // 准备 PENDING 订单 + wallet 有冻结
        // 调 /api/order/{id}/pay
        // 验证：order.status=PAID/CLOSED, wallet.frozen -= price
    }
}
```

- [ ] **Step 2: 实现 pay 端点**

```java
@PostMapping("/{id}/pay")
public ApiResponse<OrderResponse> pay(@PathVariable Long id, @RequestHeader("X-User-Id") Long userId) {
    Order o = orderService.pay(id, userId);
    return ApiResponse.ok(OrderResponse.from(o));
}
```

- [ ] **Step 3: 实现 OrderService.pay**

```java
@Transactional
public Order pay(Long orderId, Long userId) {
    Order o = orderRepository.findById(orderId).orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
    if (!o.getBuyerId().equals(userId)) throw new BusinessException(ErrorCode.FORBIDDEN);
    if (o.getStatus() != Order.Status.PENDING) throw new BusinessException(ErrorCode.AUCTION_ENDED);

    walletService.deduct(o.getBuyerId(), o.getFinalPrice(), orderId);

    o.setStatus(Order.Status.PAID);
    o.setPaidAmount(o.getFinalPrice());
    o.setPaidAt(Instant.now());
    o.setTransactionId("MOCK-" + UUID.randomUUID());
    orderRepository.save(o);

    // v1 简化：PAID 后立即 CLOSED
    o.setStatus(Order.Status.CLOSED);
    return orderRepository.save(o);
}
```

- [ ] **Step 4: 运行测试 + Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/order/
git commit -m "feat(3.2): mock pay endpoint with wallet.deduct"
```

---

### Task 3.3: 订单超时 → 流拍重拍（决策 8）

**Files:**
- Create: `auction-backend/src/main/java/com/auction/scheduler/OrderPayTimeoutScheduler.java`
- Test: `auction-backend/src/test/java/com/auction/scheduler/OrderPayTimeoutSchedulerTest.java`

**参考:** 设计文档 §8.5

- [ ] **Step 1: 写测试**

```java
class OrderPayTimeoutSchedulerTest {
    @Test
    void timeout_order_published_auction_relist() {
        // 准备：PENDING 订单 created_at + 30 分钟前
        // 执行 scheduler
        // 验证：order.status=TIMEOUT, auction.status=PENDING, Redis 清空
    }
}
```

- [ ] **Step 2: 实现 OrderPayTimeoutScheduler**

```java
@Component
public class OrderPayTimeoutScheduler {
    @Autowired OrderRepository orderRepository;
    @Autowired BidRepository bidRepository;
    @Autowired WalletService walletService;
    @Autowired StringRedisTemplate redis;
    @Autowired ApplicationEventPublisher publisher;

    @Scheduled(fixedRate = 60_000)
    public void check() {
        Instant now = Instant.now();
        List<Order> pending = orderRepository.findByStatusAndCreatedAtBefore(Order.Status.PENDING, now.minus(30, ChronoUnit.MINUTES));
        for (Order o : pending) {
            o.setStatus(Order.Status.TIMEOUT);
            orderRepository.save(o);
            // 解冻
            List<BidRecord> bids = bidRepository.findByAuctionId(o.getAuctionId());
            walletService.unfreezeAll(o.getAuctionId(), bids);
            // 发重拍事件
            publisher.publishEvent(new AuctionReListEvent(o.getAuctionId()));
        }
    }
}
```

- [ ] **Step 3: 在 AuctionReListEventListener 清理 Redis + 广播**

```java
@EventListener
public void onReListed(AuctionReListEvent e) {
    redis.delete("auction:" + e.getAuctionId() + ":current_price");
    redis.delete("auction:" + e.getAuctionId() + ":ranking");
    redis.delete("auction:" + e.getAuctionId() + ":end_time");
    // auction.status -> PENDING
    auctionRepository.findById(e.getAuctionId()).ifPresent(a -> {
        a.setStatus(Auction.Status.PENDING);
        a.setRelistCount(a.getRelistCount() + 1);
        auctionRepository.save(a);
    });
    // 广播 RE_LISTED
    ReListedMessage msg = new ReListedMessage(...);
    redisTemplate.convertAndSend("ws:auction:" + e.getAuctionId() + ":events", msg);
}
```

- [ ] **Step 4: 运行测试 + Commit**

```bash
git add auction-backend/src/main/java/com/auction/scheduler/OrderPayTimeoutScheduler.java auction-backend/src/main/java/com/auction/domain/auction/statemachine/AuctionEventListener.java
git commit -m "feat(3.3): OrderPayTimeoutScheduler + RE_LISTED flow (decision 8)"
```

---

### Task 3.4: 主播取消

**Files:**
- Modify: `auction-backend/src/main/java/com/auction/domain/auction/AuctionService.java`
- Modify: `auction-backend/src/main/java/com/auction/domain/auction/AuctionController.java`
- Test: `auction-backend/src/test/java/com/auction/domain/auction/CancelAuctionTest.java`

**参考:** 设计文档 §8.6

- [ ] **Step 1: 写测试**

```java
class CancelAuctionTest {
    @Test
    void cancel_active_unfreezes_all_bids() { /* ... */ }
    @Test
    void cancel_non_owner_throws_40301() { /* ... */ }
}
```

- [ ] **Step 2: 实现 cancel 端点 + 逻辑**

```java
@PostMapping("/{id}/cancel")
public ApiResponse<Void> cancel(@PathVariable Long id, @RequestHeader("X-User-Id") Long userId, @RequestBody Map<String, String> body) {
    auctionService.cancel(id, userId, body.get("reason"));
    return ApiResponse.ok();
}
```

```java
@Transactional
public void cancel(Long auctionId, Long userId, String reason) {
    Auction a = auctionRepository.findById(auctionId).orElseThrow();
    if (!a.getSellerId().equals(userId)) throw new BusinessException(ErrorCode.FORBIDDEN);
    if (a.getStatus() != Auction.Status.ACTIVE && a.getStatus() != Auction.Status.PENDING) {
        throw new BusinessException(ErrorCode.AUCTION_ENDED);
    }
    RLock lock = redisson.getLock("lock:auction:" + auctionId + ":cancel");
    // ... 锁 + 状态 CAS
    a.setStatus(Auction.Status.CANCELLED);
    auctionRepository.save(a);
    // 解冻所有未成交
    List<BidRecord> bids = bidRepository.findByAuctionId(auctionId);
    walletService.unfreezeAll(auctionId, bids);
    // 广播
    publisher.publishEvent(new AuctionCancelledEvent(auctionId, reason));
}
```

- [ ] **Step 3: 运行测试 + Commit**

```bash
git add auction-backend/src/main/java/com/auction/domain/auction/
git commit -m "feat(3.4): cancel auction with unfreeze + CANCELLED broadcast"
```

---

## Phase 4: 前端（Frontend）

> 目标：H5 用户端 + PC 管理后台完整可用，含动画音效亮点。预计 4 天。

---

### Task 4.1: 前端项目骨架

**Files:**
- Create: `auction-frontend/package.json`
- Create: `auction-frontend/vite.config.ts`
- Create: `auction-frontend/tsconfig.json`
- Create: `auction-frontend/index.html`
- Create: `auction-frontend/src/main.tsx`
- Create: `auction-frontend/src/App.tsx`
- Create: `auction-frontend/src/router.tsx`

**参考:** 设计文档 §4.2 前端技术栈

- [ ] **Step 1: 创建 `package.json`**

```json
{
  "name": "auction-frontend",
  "private": true,
  "version": "1.0.0",
  "type": "module",
  "scripts": {
    "dev": "vite",
    "build": "tsc && vite build",
    "preview": "vite preview"
  },
  "dependencies": {
    "react": "^18.3.0",
    "react-dom": "^18.3.0",
    "react-router-dom": "^6.23.0",
    "@stomp/stompjs": "^7.0.0",
    "axios": "^1.6.8",
    "zustand": "^4.5.2",
    "framer-motion": "^11.0.0",
    "howler": "^2.2.4",
    "dayjs": "^1.11.10",
    "antd-mobile": "^5.0.0"
  },
  "devDependencies": {
    "@types/react": "^18.3.0",
    "@types/react-dom": "^18.3.0",
    "@types/howler": "^2.2.11",
    "@vitejs/plugin-react": "^4.2.0",
    "typescript": "^5.4.0",
    "vite": "^5.2.0"
  }
}
```

- [ ] **Step 2: 创建 `vite.config.ts`**

```typescript
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': 'http://localhost:8080',
      '/ws': { target: 'ws://localhost:8080', ws: true }
    }
  }
});
```

- [ ] **Step 3: 创建 `tsconfig.json` + `index.html` + `main.tsx` + `App.tsx` + `router.tsx`**

（基础 React 18 + Router 6 配置，H5 路由 `/`, `/auction/:id`, `/pay/:orderId`, `/my-orders`；Admin 路由 `/admin`, `/admin/auctions`, `/admin/auctions/new`）

- [ ] **Step 4: 安装依赖 + 启动**

```bash
cd auction-frontend
pnpm install
pnpm dev
```

Run: 浏览器打开 `http://localhost:5173`
Expected: 看到首页

- [ ] **Step 5: Commit**

```bash
git add auction-frontend/
git commit -m "feat(4.1): Vite + React + TS + Router skeleton"
```

---

### Task 4.2: STOMP 客户端封装

**Files:**
- Create: `auction-frontend/src/ws/stompClient.ts`
- Create: `auction-frontend/src/ws/AuctionRoomConnection.ts`
- Create: `auction-frontend/src/ws/messageTypes.ts`

**参考:** 设计文档 §7.1, §7.2

- [ ] **Step 1: 写 stompClient 封装**

```typescript
import { Client, IMessage } from '@stomp/stompjs';

export interface StompConfig {
  url: string;
  token: string;
  onConnect: () => void;
  onDisconnect: () => void;
  onError: (e: any) => void;
}

export function createStompClient(cfg: StompConfig): Client {
  const client = new Client({
    brokerURL: cfg.url,
    connectHeaders: {
      Authorization: `Bearer ${cfg.token}`
    },
    reconnectDelay: 5000,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    onConnect: cfg.onConnect,
    onDisconnect: cfg.onDisconnect,
    onStompError: cfg.onError
  });
  return client;
}
```

- [ ] **Step 2: 写 AuctionRoomConnection**

```typescript
import { Client, IMessage } from '@stomp/stompjs';
import { createStompClient } from './stompClient';
import { BidBroadcast, TimerMessage, FinishedMessage, ExtendMessage } from './messageTypes';

export class AuctionRoomConnection {
  private client: Client;
  private subscriptions: any[] = [];

  constructor(token: string, auctionId: string, handlers: {
    onBid: (b: BidBroadcast) => void;
    onExtend: (e: ExtendMessage) => void;
    onTimer: (t: TimerMessage) => void;
    onFinished: (f: FinishedMessage) => void;
  }) {
    this.client = createStompClient({
      url: `ws://${location.host}/ws/auction`,
      token,
      onConnect: () => this.subscribe(auctionId, handlers),
      onDisconnect: () => console.log('WS disconnected'),
      onError: (e) => console.error('WS error', e)
    });
  }

  private subscribe(auctionId: string, handlers: any) {
    const sub = this.client.subscribe(`/topic/auction/${auctionId}`, (msg: IMessage) => {
      const data = JSON.parse(msg.body);
      switch (data.type) {
        case 'BID': handlers.onBid(data.data); break;
        case 'EXTEND': handlers.onExtend(data.data); break;
        case 'TIMER': handlers.onTimer(data.data); break;
        case 'FINISHED': handlers.onFinished(data.data); break;
      }
    });
    this.subscriptions.push(sub);
  }

  connect() { this.client.activate(); }
  disconnect() {
    this.subscriptions.forEach(s => s.unsubscribe());
    this.client.deactivate();
  }
}
```

- [ ] **Step 3: 冒烟测试**

（写一个测试页 /tmp/test-ws.tsx 验证连接 + 收到 mock 消息）

- [ ] **Step 4: Commit**

```bash
git add auction-frontend/src/ws/
git commit -m "feat(4.2): STOMP client wrapper + AuctionRoomConnection"
```

---

### Task 4.3: H5 LiveRoomPage + 视频播放（决策 10）

**Files:**
- Create: `auction-frontend/src/pages/h5/LiveRoomPage.tsx`
- Create: `auction-frontend/src/pages/h5/LiveStream.tsx`
- Create: `auction-frontend/public/livestream/demo.mp4`（占位 mp4，1MB loop）

**参考:** 设计文档 §2 决策 10

- [ ] **Step 1: 创建 LiveStream 组件**

```typescript
export function LiveStream({ url }: { url: string }) {
  return (
    <video
      src={url || '/livestream/demo.mp4'}
      autoPlay
      loop
      muted
      playsInline
      style={{ width: '100%', maxHeight: '40vh', objectFit: 'cover' }}
    />
  );
}
```

- [ ] **Step 2: 创建 LiveRoomPage 骨架**

```typescript
export function LiveRoomPage() {
  const { id } = useParams();
  const [auction, setAuction] = useState(null);

  useEffect(() => {
    axios.get(`/api/auction/${id}`).then(r => setAuction(r.data.data));
  }, [id]);

  return (
    <div>
      <LiveStream url={auction?.liveStreamUrl} />
      <h1>{auction?.title}</h1>
      {/* 倒计时 + 出价面板 + 排名 */}
    </div>
  );
}
```

- [ ] **Step 3: 准备 demo.mp4**

（找个 1MB 的 mp4 放到 `public/livestream/demo.mp4`）

- [ ] **Step 4: 浏览器验证**

Run: `pnpm dev` + 访问 `/auction/1`
Expected: 视频循环播放 + 看到商品标题

- [ ] **Step 5: Commit**

```bash
git add auction-frontend/src/pages/h5/ auction-frontend/public/livestream/
git commit -m "feat(4.3): LiveRoomPage with mp4 live stream (decision 10)"
```

---

### Task 4.4: 出价面板 + 倒计时（决策 5 rAF）

**Files:**
- Create: `auction-frontend/src/pages/h5/BiddingPanel.tsx`
- Create: `auction-frontend/src/pages/h5/RankingPanel.tsx`
- Create: `auction-frontend/src/hooks/useCountdown.ts`
- Create: `auction-frontend/src/hooks/useAuctionRoom.ts`

**参考:** 设计文档 §10.2.2

- [ ] **Step 1: 写 useCountdown hook**

```typescript
import { useEffect, useRef, useState } from 'react';

export function useCountdown(initialEndTimeMs: number) {
  const [endTimeMs, setEndTimeMs] = useState(initialEndTimeMs);
  const [remainMs, setRemainMs] = useState(initialEndTimeMs - Date.now());
  const offsetRef = useRef(Date.now() - performance.now());

  useEffect(() => {
    let raf: number;
    const tick = () => {
      const now = performance.now() + offsetRef.current;
      setRemainMs(Math.max(0, endTimeMs - now));
      if (endTimeMs - now > 0) raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, [endTimeMs]);

  useEffect(() => {
    const handler = () => {
      if (document.visibilityState === 'visible') {
        // 重对时：触发上层拉最新 endTimeMs
        // 简化：通过 ref 触发 callback
      }
    };
    document.addEventListener('visibilitychange', handler);
    return () => document.removeEventListener('visibilitychange', handler);
  }, []);

  return { remainMs, setEndTimeMs };
}
```

- [ ] **Step 2: 写 BiddingPanel**

```typescript
export function BiddingPanel({ auctionId, currentPrice, increment, maxPrice, onBid }) {
  const minBid = currentPrice + increment;
  return (
    <div className="bidding-panel">
      <div className="current-price">¥{currentPrice}</div>
      <Button
        block
        color="danger"
        onClick={() => onBid(minBid)}
        disabled={maxPrice && minBid > maxPrice}
      >
        出价 ¥{minBid}
      </Button>
    </div>
  );
}
```

- [ ] **Step 3: 写 RankingPanel**

（top-10 列表 + 我的排名）

- [ ] **Step 4: 整合到 LiveRoomPage**

```typescript
<LiveStream url={auction.liveStreamUrl} />
<CountdownTimer endTimeMs={auction.endTimeMs} />
<RankingPanel ranking={ranking} myRanking={myRanking} />
<BiddingPanel
  auctionId={id}
  currentPrice={currentPrice}
  increment={auction.increment}
  maxPrice={auction.maxPrice}
  onBid={handleBid}
/>
```

- [ ] **Step 5: 浏览器验证 + Commit**

```bash
git add auction-frontend/src/pages/h5/ auction-frontend/src/hooks/
git commit -m "feat(4.4): bidding panel + ranking + rAF countdown (decision 5)"
```

---

### Task 4.5: 动画与音效（评分亮点）

**Files:**
- Create: `auction-frontend/src/audio/AudioManager.ts`
- Create: `auction-frontend/src/components/feedback/LeadingToast.tsx`
- Create: `auction-frontend/src/components/feedback/OutbidToast.tsx`
- Create: `auction-frontend/src/components/feedback/ExtendBanner.tsx`
- Create: `auction-frontend/src/components/feedback/SoldConfetti.tsx`
- Create: `auction-frontend/public/audio/bid.mp3` 等 6 个文件（占位 mp3）
- Modify: `auction-frontend/src/pages/h5/LiveRoomPage.tsx`（触发反馈）

**参考:** 设计文档 §10（评分亮点 1）

- [ ] **Step 1: 准备音效文件**

（6 个 mp3 各 100KB，临时生成或网上找免费的）

- [ ] **Step 2: 实现 AudioManager**

```typescript
import { Howl } from 'howler';

export class AudioManager {
  private howls: Record<string, Howl> = {};
  private muted = false;

  init() {
    const sounds = ['bid', 'outbid', 'tick', 'extend', 'win', 'sold'];
    sounds.forEach(name => {
      this.howls[name] = new Howl({ src: [`/audio/${name}.mp3`], volume: 0.5 });
    });
  }

  play(name: string) {
    if (this.muted) return;
    if (document.visibilityState !== 'visible') return;  // 守卫
    this.howls[name]?.play();
  }

  setMuted(m: boolean) { this.muted = m; }
  unmuteOnUserGesture() { Howler.unmute(); }  // iOS Safari
}
```

- [ ] **Step 3: 实现 4 个反馈组件（用 Framer Motion）**

```typescript
// LeadingToast.tsx
export function LeadingToast() {
  return (
    <motion.div
      initial={{ scale: 0, opacity: 0 }}
      animate={{ scale: 1, opacity: 1 }}
      exit={{ scale: 0, opacity: 0 }}
      className="toast-leading"
    >
      🎉 领先！
    </motion.div>
  );
}
```

- [ ] **Step 4: 在 LiveRoomPage 整合反馈触发**

```typescript
const handleBidBroadcast = (bid: BidBroadcast) => {
  if (bid.userId === currentUserId) {
    if (bid.ranking === 1) {
      audio.play('bid');
      toast.leading();
    }
  } else if (bid.previousLeaderId === currentUserId) {
    audio.play('outbid');
    toast.outbid();
    if (navigator.vibrate) navigator.vibrate(200);
  }
  if (bid.newEndTimeMs !== endTimeMs) {
    audio.play('extend');
    toast.extend();
  }
};
```

- [ ] **Step 5: prefers-reduced-motion 守卫**

```typescript
const prefersReducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
// 在 animate 中根据此选择 reduced variant
```

- [ ] **Step 6: 浏览器验证 + Commit**

```bash
git add auction-frontend/src/audio/ auction-frontend/src/components/feedback/ auction-frontend/public/audio/
git commit -m "feat(4.5): animations + audio feedback (highlight 1)"
```

---

### Task 4.6: 支付页 + 我的订单

**Files:**
- Create: `auction-frontend/src/pages/h5/PaymentPage.tsx`
- Create: `auction-frontend/src/pages/h5/MyOrdersPage.tsx`

**参考:** 设计文档 §8.4

- [ ] **Step 1: 写 PaymentPage**

```typescript
export function PaymentPage() {
  const { orderId } = useParams();
  const [order, setOrder] = useState(null);
  const [paying, setPaying] = useState(false);

  const pay = async () => {
    setPaying(true);
    try {
      await axios.post(`/api/order/${orderId}/pay`, {}, { headers: { 'X-User-Id': currentUserId } });
      toast.success('支付成功！');
      navigate('/my-orders');
    } catch (e) {
      toast.error('支付失败');
    } finally {
      setPaying(false);
    }
  };

  return (
    <Card>
      <h2>订单 #{orderId}</h2>
      <p>金额：¥{order?.finalPrice}</p>
      <Button block onClick={pay} loading={paying}>确认支付（模拟）</Button>
    </Card>
  );
}
```

- [ ] **Step 2: 写 MyOrdersPage**

```typescript
export function MyOrdersPage() {
  const [orders, setOrders] = useState([]);
  useEffect(() => {
    axios.get(`/api/user/${currentUserId}/orders`).then(r => setOrders(r.data.data));
  }, []);
  return <List>{orders.map(o => <List.Item key={o.id}>...</List.Item>)}</List>;
}
```

- [ ] **Step 3: 浏览器验证 + Commit**

```bash
git add auction-frontend/src/pages/h5/PaymentPage.tsx auction-frontend/src/pages/h5/MyOrdersPage.tsx
git commit -m "feat(4.6): payment page (mock) + my orders"
```

---

### Task 4.7: 管理后台 — 创建拍卖

**Files:**
- Create: `auction-frontend/src/pages/admin/DashboardPage.tsx`
- Create: `auction-frontend/src/pages/admin/AuctionCreatePage.tsx`
- Create: `auction-frontend/src/pages/admin/AdminLayout.tsx`

**参考:** 设计文档 §3.3 商家/主播端

- [ ] **Step 1: 写 AdminLayout + DashboardPage**

（菜单 + Dashboard 概览：今日成交 / 拍卖中 / 待开始）

- [ ] **Step 2: 写 AuctionCreatePage 表单**

```typescript
<Form onFinish={handleCreate}>
  <Form.Item name="title" label="商品标题" rules={[{ required: true }]}><Input /></Form.Item>
  <Form.Item name="liveStreamUrl" label="直播源 URL"><Input placeholder="/livestream/demo.mp4" /></Form.Item>
  <Form.Item name="startPrice" label="起拍价"><InputNumber min={0} /></Form.Item>
  <Form.Item name="increment" label="加价幅度"><InputNumber min={0.01} max={10000} /></Form.Item>
  <Form.Item name="maxPrice" label="封顶价（可选）"><InputNumber /></Form.Item>
  <Form.Item name="autoExtend" label="自动延时" valuePropName="checked"><Switch defaultChecked /></Form.Item>
  <Form.Item name="durationSeconds" label="时长（秒）"><InputNumber min={60} max={86400} defaultValue={300} /></Form.Item>
  <Form.Item name="startTime" label="开始时间"><DatePicker showTime /></Form.Item>
  <Button type="primary" htmlType="submit">发布</Button>
</Form>
```

- [ ] **Step 3: 提交逻辑**

```typescript
const handleCreate = async (values) => {
  await axios.post('/api/admin/auction', values, { headers: { 'X-User-Id': currentUserId } });
  navigate('/admin/auctions');
};
```

- [ ] **Step 4: 浏览器验证 + Commit**

```bash
git add auction-frontend/src/pages/admin/
git commit -m "feat(4.7): admin dashboard + auction create form"
```

---

### Task 4.8: 管理后台 — 拍卖管理 + 取消

**Files:**
- Create: `auction-frontend/src/pages/admin/AuctionManagePage.tsx`
- Create: `auction-frontend/src/pages/admin/OrderManagePage.tsx`

- [ ] **Step 1: 写 AuctionManagePage 列表**

```typescript
<Table
  dataSource={auctions}
  columns={[
    { title: 'ID', dataIndex: 'id' },
    { title: '标题', dataIndex: 'title' },
    { title: '状态', dataIndex: 'status', render: (s) => <Tag>{s}</Tag> },
    { title: '当前价', dataIndex: 'currentPrice' },
    { title: '操作', render: (_, r) => (
      r.status === 'PENDING' || r.status === 'ACTIVE' ? (
        <Button danger onClick={() => handleCancel(r.id)}>取消</Button>
      ) : null
    ) }
  ]}
/>
```

- [ ] **Step 2: 实现取消**

```typescript
const handleCancel = async (id) => {
  const reason = prompt('取消原因');
  await axios.post(`/api/admin/auction/${id}/cancel`, { reason }, { headers: { 'X-User-Id': currentUserId } });
  message.success('已取消');
  refresh();
};
```

- [ ] **Step 3: OrderManagePage（订单列表）**

（v1 简化：成交订单列表 + 状态）

- [ ] **Step 4: 浏览器验证 + Commit**

```bash
git add auction-frontend/src/pages/admin/
git commit -m "feat(4.8): admin auction manage + cancel + order list"
```

---

## Phase 5: 集成与打磨（Integration & Polish）

> 目标：可观测性 + 数据归档 + 端到端冒烟。预计 2 天。

---

### Task 5.1: 结构化日志 + traceId 透传

**Files:**
- Create: `auction-backend/src/main/resources/logback-spring.xml`
- Modify: `auction-backend/src/main/java/com/auction/config/WebSocketConfig.java`（STOMP 头加 traceId）
- Create: `auction-backend/src/main/java/com/auction/util/TraceIdUtil.java`
- Create: `auction-backend/src/main/java/com/auction/ws/TraceIdInterceptor.java`

**参考:** 设计文档 §11.1, §11.3

- [ ] **Step 1: 写 logback-spring.xml（logstash-encoder）**

```xml
<configuration>
  <appender name="JSON" class="ch.qos.logback.core.ConsoleAppender">
    <encoder class="net.logstash.logback.encoder.LogstashEncoder">
      <includeMdcKeyName>traceId</includeMdcKeyName>
      <includeMdcKeyName>auctionId</includeMdcKeyName>
      <includeMdcKeyName>userId</includeMdcKeyName>
    </encoder>
  </appender>
  <root level="INFO">
    <appender-ref ref="JSON" />
  </root>
</configuration>
```

- [ ] **Step 2: 实现 TraceIdUtil + Interceptor（HTTP 头 X-Trace-Id）**

- [ ] **Step 3: STOMP CONNECT 头 traceId**

（在 UserIdChannelInterceptor 注入 traceId 到 MDC）

- [ ] **Step 4: 验证日志输出**

Run: 启动应用 + 发一个出价请求
Expected: 控制台看到 JSON 日志，含 `traceId`, `auctionId`, `userId`, `event`, `latencyMs`

- [ ] **Step 5: Commit**

```bash
git add auction-backend/src/main/resources/logback-spring.xml auction-backend/src/main/java/com/auction/util/TraceIdUtil.java auction-backend/src/main/java/com/auction/ws/TraceIdInterceptor.java
git commit -m "feat(5.1): structured logging with traceId propagation (design §11)"
```

---

### Task 5.2: Prometheus 指标

**Files:**
- Modify: `auction-backend/src/main/resources/application.yml`
- Create: `auction-backend/src/main/java/com/auction/observability/MetricsConfig.java`

**参考:** 设计文档 §11.2

- [ ] **Step 1: 暴露 /actuator/prometheus**

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,prometheus,metrics
  metrics:
    tags:
      application: ${spring.application.name}
```

- [ ] **Step 2: 在 BidService / WalletService 加计数器**

```java
private final Counter bidAccepted = Counter.builder("auction.bid.accepted").register(Metrics.globalRegistry);
private final Counter bidRejected = Counter.builder("auction.bid.rejected").tag("reason", "deboounce").register(Metrics.globalRegistry);
// ...
```

- [ ] **Step 3: 验证**

Run: `curl http://localhost:8080/actuator/prometheus | grep auction_bid`
Expected: 看到 `auction_bid_accepted_total` 等指标

- [ ] **Step 4: Commit**

```bash
git add auction-backend/
git commit -m "feat(5.2): Prometheus metrics for bid/wallet/extend (design §11.2)"
```

---

### Task 5.3: 数据归档（bid_record 冷表）

**Files:**
- Create: `auction-backend/src/main/resources/db/migration/V6__init_bid_record_archive.sql`
- Create: `auction-backend/src/main/java/com/auction/scheduler/BidArchiveScheduler.java`

**参考:** 设计文档 §12.2

- [ ] **Step 1: 创建归档表（无分区）**

```sql
CREATE TABLE bid_record_archive LIKE bid_record;
ALTER TABLE bid_record_archive REMOVE PARTITIONING;
```

- [ ] **Step 2: 实现 BidArchiveScheduler**

（每月 1 号凌晨 3 点：6 个月前的 bid 移到 bid_record_archive，限制 10000 行/批）

- [ ] **Step 3: 测试 + Commit**

```bash
git add auction-backend/src/main/resources/db/migration/V6__init_bid_record_archive.sql auction-backend/src/main/java/com/auction/scheduler/BidArchiveScheduler.java
git commit -m "feat(5.3): bid_record monthly archival to cold table (design §12)"
```

---

### Task 5.4: 端到端冒烟测试

**Files:**
- Create: `auction-backend/src/test/java/com/auction/E2ESmokeTest.java`

**参考:** 设计文档 §13.1

- [ ] **Step 1: 写 E2E 流程测试**

```java
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class E2ESmokeTest {
    @Autowired MockMvc mvc;
    @Autowired AuctionRepository auctionRepository;
    @Autowired OrderRepository orderRepository;

    @Test
    void full_lifecycle() throws Exception {
        // 1. 注册主播 + 买家
        // 2. 主播发拍
        // 3. 买家出价
        // 4. 时间到 → ENDED
        // 5. 验证订单已建
        // 6. 模拟支付
        // 7. 验证钱包已扣
    }
}
```

- [ ] **Step 2: 运行 E2E**

Run: `mvn test -Dtest=E2ESmokeTest`
Expected: PASS

- [ ] **Step 3: Commit**

```bash
git add auction-backend/src/test/java/com/auction/E2ESmokeTest.java
git commit -m "test(5.4): E2E smoke test for full auction lifecycle"
```

---

## Phase 6: 压测与验收（Stress & Validation）

> 目标：1000+ 并发验证 + 验收场景全过。预计 2 天。

---

### Task 6.1: k6 压测脚本（H3, H4 验证）

**Files:**
- Create: `k6/bid-load-test.js`
- Create: `k6/ws-load-test.js`

**参考:** 设计文档 §13.1 H3, H4

- [ ] **Step 1: 写 HTTP 出价压测**

```javascript
import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  stages: [
    { duration: '30s', target: 100 },
    { duration: '1m', target: 1000 },
    { duration: '30s', target: 0 }
  ],
  thresholds: {
    'http_req_duration': ['p(95)<200'],
    'http_req_failed': ['rate<0.01']
  }
};

const BASE = 'http://localhost:8080';

export default function() {
  // 注册或登录
  const phone = `13800${Math.floor(Math.random() * 1000000)}`;
  const reg = http.post(`${BASE}/api/user/register`, JSON.stringify({
    phone, nickname: `user-${__VU}`
  }), { headers: { 'Content-Type': 'application/json' } });
  const token = reg.json('data.token');
  const userId = reg.json('data.userId');

  // 出价
  const bid = http.post(`${BASE}/api/auction/1/bid`, JSON.stringify({ price: 100 }), {
    headers: { 'Content-Type': 'application/json', 'Authorization': `Bearer ${token}` }
  });
  check(bid, { 'bid accepted': (r) => r.status === 200 });
  sleep(0.1);
}
```

- [ ] **Step 2: 写 WS 连接压测**

```javascript
import ws from 'k6/ws';
import { check } from 'k6';

export const options = {
  vus: 1000,
  duration: '5m'
};

export default function() {
  const url = `ws://localhost:8080/ws/auction?token=...`;
  ws.connect(url, null, (socket) => {
    socket.on('open', () => {
      socket.send(JSON.stringify({ type: 'SUBSCRIBE', destination: '/topic/auction/1' }));
    });
    socket.on('message', (data) => {
      // 记录延迟
    });
    socket.setTimeout(() => socket.close(), 30000);
  });
}
```

- [ ] **Step 3: 运行压测**

Run: `k6 run k6/bid-load-test.js`
Expected: QPS > 1000, P95 latency < 200ms, error rate < 1%

- [ ] **Step 4: Commit**

```bash
git add k6/
git commit -m "test(6.1): k6 load test for 1000+ concurrent users (H4)"
```

---

### Task 6.2: 竞态测试套件

**Files:**
- Create: `auction-backend/src/test/java/com/auction/RaceConditionTest.java`

**参考:** 设计文档 §13.1 H6, §13.2

- [ ] **Step 1: 写所有竞态测试**

```java
class RaceConditionTest {
    @Test
    void concurrent_100_bids_only_1_succeeds() { /* H6 */ }

    @Test
    void t_9_5s_bid_triggers_extend() { /* decision 3 */ }

    @Test
    void concurrent_end_only_1_order_created() { /* §8.3 */ }

    @Test
    void bid_in_1s_5_times_only_1_succeeds() { /* 防抖 */ }

    @Test
    void cross_node_broadcast_works() { /* decision 11 */ }
}
```

- [ ] **Step 2: 运行全部**

Run: `mvn test -Dtest=RaceConditionTest`
Expected: ALL PASS

- [ ] **Step 3: Commit**

```bash
git add auction-backend/src/test/java/com/auction/RaceConditionTest.java
git commit -m "test(6.2): race condition test suite (H6, decision 3/8/11)"
```

---

### Task 6.3: 验收场景最终验证

**Files:**
- Create: `docs/superpowers/ACCEPTANCE_REPORT.md`

**参考:** 设计文档 §13 全部

- [ ] **Step 1: 跑全部测试**

Run: `mvn test`
Expected: ALL PASS

- [ ] **Step 2: 跑 k6 压测**

Run: `k6 run k6/bid-load-test.js && k6 run k6/ws-load-test.js`
Expected: QPS > 1000, P95 < 100ms

- [ ] **Step 3: 浏览器手动跑端到端**

- [ ] **Step 4: 写验收报告**

```markdown
# 验收报告

## 课题硬指标（H1-H8）
- H1 规则: PASS
- H2 自动延时: PASS
- H3 毫秒级同步: PASS
- H4 1000+ 用户: PASS (k6 报告: ...)
- H5 自动重连: PASS
- H6 不扣双钱: PASS
- H7 毫秒倒计时: PASS
- H8 排名一致: PASS

## 评分亮点
- ⚡ 高并发架构: PASS (2 节点 + 1000 QPS)
- 💫 动画音效: PASS

## 决策兑现（D1-D11）
D1-D11: 全部按设计文档实施
```

- [ ] **Step 5: Commit + Tag**

```bash
git add docs/superpowers/ACCEPTANCE_REPORT.md
git commit -m "docs(6.3): final acceptance report"
git tag v1.0
```

---

## 总结

| Phase | 任务数 | 预计工时 |
|-------|-------|----------|
| Phase 0: 基础设施 | 6 | ~10h |
| Phase 1: 后端核心 | 5 | ~10h |
| Phase 2: 实时通信 | 8 | ~16h |
| Phase 3: 订单与支付 | 4 | ~6h |
| Phase 4: 前端 | 8 | ~16h |
| Phase 5: 集成与打磨 | 4 | ~6h |
| Phase 6: 压测与验收 | 3 | ~6h |
| **总计** | **38 任务** | **~70h** |

**关键里程碑：**
- ✅ Phase 0 完：可启动的 Spring Boot + 数据库
- ✅ Phase 1 完：REST API 全可用
- ✅ Phase 2 完：实时竞拍核心 + 2 节点集群
- ✅ Phase 3 完：端到端业务闭环
- ✅ Phase 4 完：用户 / 主播端 UI + 动画音效亮点
- ✅ Phase 5 完：可观测性 + 数据归档
- ✅ Phase 6 完：1000+ 用户压测通过 + 验收报告

---

**计划文档结束**  
执行时按 phase 顺序，每 phase 内部按任务顺序执行。每个 task 完成后立即 commit。
