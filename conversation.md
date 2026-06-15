# 构建高可用降级框架

> **Workspace:** /home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17

---

**User**

构建“高可用降级框架”，在数据库高延迟或认证服务异常时，针对读接口提供缓存降级、写接口返回可重试错误码、后台补偿任务恢复，要求保留安全边界不放宽授权，并附容量压测与降级演练方案。

**Assistant**

我先了解一下现有代码库的结构和技术栈，然后再规划实现。

现在我将阅读核心源文件，以了解其架构、服务和安全配置：

让我再读取几个关键文件，以便理解整体架构：

现在我对代码库有了全面的了解。这是一个 Spring Boot 3.0.4 电子钱包应用程序，使用 PostgreSQL、JWT 认证和基于角色的访问控制。接下来我将规划并实现高可用降级框架。

现在我来创建降级核心类。我将并行创建这三个文件：

现在让我来创建 `PendingWrite` 实体、其仓库以及 DB 迁移：

现在是核心 AOP 切面——最关键的组件：

现在创建 CompensationScheduler:

现在创建 DegradationAdminController 并更新现有的文件：

现在更新现有文件 - GlobalExceptionHandler, MessageKeys, messages.properties, application.yml, 和 SecurityConfig:

现在更新 `MessageKeys` 和 `messages.properties`:

现在读取并更新 messages.properties:

现在更新 application.yml：

现在更新 SecurityConfig 以确保在降级期间身份验证不被绕过：

现在我需要更新 `AuthTokenFilter`，以便在降级期间处理 `DB` 故障。这是关键的安全边界部分——当 `DB` 宕机时，我们仍然需要验证 `JWT`，我们可以缓存用户详情，但绝不绕过 `auth`：

现在我需要检查 `UserDetailsImpl`，以了解其构建器模式：

我需要修复 `UserDetailsCache`，因为 `UserDetailsImpl` 使用构造函数而不是 `@Builder`：

现在更新 `AuthTokenFilter` 以使用 `UserDetailsCache` 在降级期间：

现在更新 SecurityConfig 以将 UserDetailsCache 传递给 AuthTokenFilter:

现在我来在主应用程序上启用调度，并创建单元测试：

现在，我来创建单元测试：

现在让我来创建压力测试和演练方案，然后验证编译情况：

Caffeine 包的导入存在问题。项目使用 Java 17，但似乎 Caffeine 依赖项可能尚未正确解析。让我检查并修复：

依赖项看起来是正确的。问题可能在于 `caffeine` 在缓存下载之前就已编译。让我尝试进行一次完整的重建：

找到问题了！Caffeine 使用 `com.github.benmanes`（没有连字符）作为 Java 包，而不是 `com.github.ben-manes`。让我来修复导入问题：

构建成功！现在，我来运行单元测试：

需要修复的两个测试失败是，由于半开逻辑中的竞态条件。问题在于 `allowRequest()` 会将 `DEGRADED` 转换为 `DEGRADED`（重新进入），并且 `recordSuccess()` 检查 `halfOpenCallCount >= halfOpenAllowedCalls`，但 `allowRequest` 已经递增了计数器。让我来修复 DegradationManager 逻辑：

问题在于，从 `CIRCUIT_OPEN` 到 `DEGRADED` 的转换调用没有增加半开计数器。让我修复 `allowRequest` 方法，使其在转换期间也增加计数器：

所有 23 个测试都通过了。现在，我来创建压测和演练脚本：

现在让我进行最后的编译检查，以确保一切都整洁无误：

全部构建通过，23 个单元测试全部通过。下面是完整的"高可用降级框架"实现总结：

---

## 高可用降级框架 — 完整实现

### 一、架构总览

```
请求 → AuthTokenFilter(安全边界) → Controller → DegradationAspect(AOP拦截)
                                                    ↓
                                          DegradationManager(熔断器)
                                          ├── NORMAL → 正常执行,缓存结果
                                          ├── DEGRADED → 读:缓存降级 / 写:可重试错误码
                                          └── CIRCUIT_OPEN → 读:缓存降级 / 写:补偿队列

后台: CompensationScheduler(@Scheduled) → 重试 pending_writes 表中的失败写操作
```

### 二、新增文件清单

| 文件 | 职责 |
|---|---|
| [DegradationLevel.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/DegradationLevel.java) | 三态枚举：NORMAL / DEGRADED / CIRCUIT_OPEN |
| [DegradationConfig.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/DegradationConfig.java) | `@ConfigurationProperties` 配置阈值（DB延迟、失败次数、熔断时长等） |
| [DegradationManager.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/DegradationManager.java) | 核心熔断器：失败计数→熔断→半开探测→恢复，含 `forceOpen/forceClose/forceDegraded` |
| [CacheFallbackStore.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/CacheFallbackStore.java) | 基于 Caffeine 的读缓存降级存储，序列化为 JSON 保证类型安全 |
| [UserDetailsCache.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/UserDetailsCache.java) | 认证用户详情缓存，DB 不可用时仍可验证 JWT + 角色授权 |
| [PendingWrite.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/PendingWrite.java) | 补偿持久化实体，含重试次数、下次重试时间、死信状态 |
| [PendingWriteRepository.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/PendingWriteRepository.java) | 补偿记录 JPA Repository |
| [ServiceDegradedException.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/ServiceDegradedException.java) | 写操作降级异常，携带 `errorCode`/`retryAfterSeconds`/`compensationId` |
| [RetryableErrorResponse.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/RetryableErrorResponse.java) | 结构化降级响应 DTO |
| [DegradationAspect.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/DegradationAspect.java) | AOP 切面：读方法→缓存降级；写方法→补偿持久化+可重试错误码 |
| [CompensationScheduler.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/CompensationScheduler.java) | `@Scheduled` 后台补偿任务，指数退避重试，死信队列 |
| [DegradationAdminController.java](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/java/com/github/yildizmy/degradation/DegradationAdminController.java) | 管理端点：状态查询、强制开/关熔断器、清缓存、补偿计数 |
| [V6__add_pending_writes_table.sql](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/resources/db/migration/V6__add_pending_writes_table.sql) | 补偿表 DDL |
| [stress_test.sh](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/resources/docs/stress_test.sh) | 容量压测 + 降级演练脚本 |

### 三、核心机制

#### 1. 读接口缓存降级
- `DegradationAspect` 拦截所有 `WalletService.findXxx`、`TransactionService.findXxx` 等读方法
- NORMAL 状态下执行成功后写入 `CacheFallbackStore`（Caffeine TTL=60s）
- 熔断/降级状态下优先返回缓存数据，无缓存才返回 503

#### 2. 写接口可重试错误码
- 拦截 `create`/`transferFunds`/`addFunds`/`withdrawFunds`/`signup`/`login` 等写方法
- 熔断时持久化到 `pending_writes` 表，返回 HTTP 503 + 响应头：
  ```json
  {
    "status": 503,
    "errorCode": "DEGRADATION_WRITE_DEFERRED",
    "retryAfterSeconds": 30,
    "compensationId": "uuid-xxx",
    "degradationLevel": "CIRCUIT_OPEN"
  }
  ```
  + `Retry-After` 响应头
  + `X-Compensation-Id` 响应头

#### 3. 后台补偿恢复
- `CompensationScheduler` 按 `compensation-retry-interval-ms` 定时扫描 PENDING 记录
- 指数退避重试（2^n × base ± 10% jitter）
- 超过 `compensation-max-retries`(5) 次进入 DEAD_LETTER 状态

#### 4. 安全边界不放宽授权
- **AuthTokenFilter**：JWT 签名验证不依赖 DB（纯令牌校验）
- **UserDetailsCache**：缓存用户详情+角色权限，DB 不可用时从缓存加载，**绝不跳过认证**
- **@PreAuthorize**：所有 Controller 方法（含降级管理端点）均保留角色校验
- **SecurityConfig**：降级管理端点不加入 AUTH_WHITELIST，必须认证才能访问
- 降级期间未携带有效 JWT 的请求仍返回 401

### 四、配置项 ([application.yml](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/resources/application.yml#L75-L87))

```yaml
app:
  degradation:
    enabled: true
    db-latency-threshold-ms: 3000      # 触发降级的DB延迟阈值
    auth-timeout-threshold-ms: 5000    # 认证超时阈值
    failure-threshold: 5               # 连续失败次数打开熔断器
    circuit-open-duration-ms: 30000    # 熔断器打开持续时间
    half-open-probe-interval-ms: 10000 # 半开探测间隔
    half-open-allowed-calls: 3         # 半开允许的探测请求数
    cache-ttl-seconds: 60              # 缓存TTL
    cache-max-size: 1000               # 缓存最大条目数
    compensation-retry-interval-ms: 60000  # 补偿重试间隔
    compensation-max-retries: 5            # 最大重试次数
```

### 五、压测与降级演练

[stress_test.sh](file:///home/jiangyong/ws/bytedance/solo0601/JY-077/JY-077-17/backend/src/main/resources/docs/stress_test.sh) 支持 4 种模式：

```bash
# 全量压测（读+写+混合）
./stress_test.sh http://localhost:8080 full

# 降级演练（强制开熔断→验证降级→验证安全→恢复）
./stress_test.sh http://localhost:8080 drill

# 仅读压力测试
./stress_test.sh http://localhost:8080 read

# 仅写压力测试
./stress_test.sh http://localhost:8080 write
```

**降级演练 8 步流程**：
1. 查看当前降级状态
2. 强制打开熔断器（模拟 DB 宕机）
3. 读请求验证缓存降级（期望缓存数据或 503）
4. 写请求验证补偿延迟（期望 503 + compensationId）
5. 查看缓存命中率和补偿队列
6. **验证安全边界**：无 JWT 请求仍被 401 拒绝
7. 关闭熔断器（模拟 DB 恢复）
8. 验证正常操作恢复

---

