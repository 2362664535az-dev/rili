# AgentFlow 源码级架构讲解与秋招面试防拷打手册

> 面向秋招 **Agent 后端开发 / AI Infra / Java 分布式后端** 岗位：帮你彻底吃透项目每一层设计与核心代码，做到面试官随便顺着一条链路往下挖都能对答如流。

---

## 一、 用一句话向面试官讲清这个项目

> **AgentFlow** 是我基于分布式调度框架 **Disjob 3.0**（Spring Boot 3.5 + JDK 17）从零设计并落地的**团队级分布式 Coding Agent 排期与编排平台**（类似自托管版 Claude Code Cloud / Devin Control Plane）。
>
> 团队成员在共享排期日历上为实验室 Git 仓库编排并发开发任务与前置依赖 DAG；到达预约时间且前置任务人工审批合并后，由 **Disjob 动态分片**分发到隔离的 Coding Worker 集群，在 **Git Worktree 独立分支 + 受限 Docker 沙箱**中驱动 **Claude Code CLI（接入 DeepSeek Anthropic 兼容 API）**自动写代码并跑单测；控制面实时解析 `stream-json` 结构化轨迹流、统计 Token 预算与熔断、通过 **Redis Pub/Sub + SSE（支持 `Last-Event-ID` 断线续传）**推送给前端，最终在 **Git Diff 人工代码审查门禁（HITL）**完成一键合并或携带 `session_id` 原分支打回续改。

---

## 二、 系统全景架构与核心数据流

```mermaid
flowchart TB
    FE["React 18 + TS 团队共享排期日历\n(日历排期 / DAG视图 / SSE实时终端 / Diff审批)"]
    SRV["agentflow-server (Port 8080)\nREST API + SSE Hub + Disjob Supervisor"]
    MYSQL[("MySQL\ndisjob 调度库 + agentflow 业务库")]
    REDIS[("Redis\nDisjob 注册中心 + Lua 限流/并发槽位 + Pub/Sub")]
    CW["control-worker (agentflow-control)\n到期任务激活 / DAG推进 / 租约回收 / 孤儿容器GC"]
    W1["coding-worker #1 (agentflow-coding)\nJobSplitter 分片 + CAS租约 + 心跳续租"]
    W2["coding-worker #2 (agentflow-coding)\nJobSplitter 分片 + CAS租约 + 心跳续租"]
    WT["Git Worktree 独立分支\nagent/task-N-run-M"]
    SB["Docker Sandbox / Claude Code CLI\n(--output-format stream-json -> DeepSeek API)"]

    FE -->|REST API & SSE| SRV
    SRV <--> MYSQL
    SRV <--> REDIS
    SRV -.->|Disjob RPC 分发| CW
    SRV -.->|Disjob JobSplitter 并发分片| W1
    SRV -.->|Disjob JobSplitter 并发分片| W2
    CW <--> MYSQL
    W1 --> WT --> SB
    W2 --> WT
    W1 -->|af_agent_event + Pub/Sub| REDIS
    REDIS -->|事件扇出| SRV
```

---

## 三、 逐模块核心源码导读（面试按图索骥）

### 1. 数据隔离与多数据源设计
* **核心文件**：`agentflow/agentflow-core/src/main/java/cn/agentflow/core/config/AgentFlowCoreConfig.java`
* **面试讲解点**：
  * `agentflow-server` 同时内嵌了 Disjob Supervisor（使用 `disjob.datasource.disjob` 连接 `disjob` 库）和自身业务服务（连接 `agentflow` 库）。
  * Spring Boot 的 `DataSourceAutoConfiguration` 带有 `@ConditionalOnMissingBean(DataSource.class)`，若不显式隔离，Disjob 注册的 `disjobDataSource` 会导致业务 Mapper 错误绑库。
  * 我们显式声明 `@Primary` 的 `agentFlowDataSource`、`agentFlowSqlSessionFactory`、`agentFlowTransactionManager` 并通过 `@MapperScan(sqlSessionFactoryRef = "agentFlowSqlSessionFactory")` 做到两套库完全隔离。

### 2. 多人协作一致性：乐观锁 + Kahn 拓扑环检测
* **核心文件**：
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ScheduleTaskService.java`
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/DagValidator.java`
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfScheduleTaskMapper.java`
* **面试讲解点**：
  * **乐观锁防覆盖**：多人同时在共享日历编辑同一任务时，更新 SQL 强制带 `WHERE id = #{id} AND version = #{version}`；旧版本提交影响行数为 0，抛出 `OptimisticLockConflictException` 返回 HTTP `409 Conflict`（实测已验证）。
  * **DAG 防死锁**：创建/修改任务依赖关系时，使用 **Kahn 拓扑排序算法**（入度表 + 队列 BFS）检测是否形成环（如 `A -> B -> A` 或自依赖），有环直接返回 HTTP `400 Bad Request` 拒绝落库。

### 3. Disjob 分布式调度、动态分片与异构分组
* **核心文件**：
  * `agentflow/agentflow-worker/src/main/java/cn/agentflow/worker/executor/ControlReconciliationJobExecutor.java`
  * `agentflow/agentflow-worker/src/main/java/cn/agentflow/worker/executor/CodingDispatchJobExecutor.java`
  * `sql/mysql-agentflow.sql`
* **面试讲解点**：
  * **为什么不把每个排期任务注册成一条 Disjob Job？** 排期任务数量动态增长、依赖会随时修改、且涉及审批暂停/打回重跑。我们将业务状态真相保存在 MySQL，Disjob 专注做好它最擅长的**高可用分布式调度、Worker 集群管理、动态分片与负载隔离**。
  * **异构 Worker Group 隔离**：控制面巡检跑在轻量 `agentflow-control` 组，重负载的 Coding Agent + Docker 沙箱跑在 `agentflow-coding` 组，互不抢占线程池与容器资源。
  * **关键坑点（面试超大加分项）**：`agentflow-coding-dispatch-job` 的 Disjob `collision_strategy` 必须设为 **`1`（并发执行）**，而不能设为 `4`（丢弃）；否则当一个 60 秒的 Coding 任务在跑时，3 秒后新排期的任务会被 Disjob 阻塞。因为我们在业务侧有原子 CAS 租约，并发调度既能做到新任务 3 秒内被 `JobSplitter` 切分派发给空闲 Worker，又绝不会重复执行已在跑的 Run！
  * **`onStop()` 联动强杀**：重写 Disjob `TaskExecutor.onStop()`，当外部触发取消/停止时立即调用 `executionEngine.stopRun(runId)` 强杀运行中的 Docker 容器或子进程。

### 4. 分布式一致性核心：CAS 租约 + Fencing Token + 心跳续租 + 故障恢复
* **核心文件**：
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfRunMapper.java`
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java`
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java`
* **面试讲解点**：
  * **原子 CAS 抢占**：Worker 拿到分片 `runId` 后，执行 `UPDATE af_run SET status='RUNNING', lease_token=lease_token+1, lease_until=NOW()+60s, attempt_no=attempt_no+1 WHERE id=? AND status='READY' AND version=?`。只有返回影响行数=1 才真正获得执行权和单调递增的 **Fencing Token (`lease_token`)**。
  * **防假死脑裂（Martin Kleppmann Fencing Token 思想）**：Worker 执行期间每 20 秒续租，每次续租、保存 `session_id`、以及最终回写 `WAITING_APPROVAL` + Diff 时，SQL 都强制校验 `AND lease_token = #{myLeaseToken}`。如果旧 Worker 发生 Full GC 卡顿导致租约被新 Worker 接管（`lease_token` 变为 2），旧 Worker 恢复后所有写库操作都会被数据库直接拒绝，并且心跳发现续租返回 0 时主动自杀终止容器！
  * **Kill Worker 故障恢复与孤儿容器 GC**：`control-worker` 周期扫描 `status='RUNNING' AND lease_until < NOW()` 的失联任务，先按容器 Label `agentflow.run_id={runId}` 强制清理宿主机可能残留的孤儿 Docker 容器，释放 Redis 并发槽位，再原子重置为 `READY`。实测接管耗时 **3.22 秒**（`lease_token` 1 → 2，从宕机节点无缝漂移到健康节点 `coding-worker:8083`）。

### 5. 双层执行隔离 + 协议级 `stream-json` 解析 + 预算熔断
* **核心文件**：
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/GitWorktreeManager.java`
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/AgentExecutionEngine.java`
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/ClaudeStreamJsonParser.java`
* **面试讲解点**：
  * **并发写同一仓库零冲突**：基于 `git worktree add -b agent/task-{id}-run-{runId}` 为每个 Run 分配独立目录与独立分支；对同一仓库的 `worktree/merge` 元数据操作使用按 `repoPath` 粒度的 `ReentrantLock` 串行保护，代码执行阶段完全并行。
  * **受限容器沙箱 + 策略模式可插拔引擎**：`AgentExecutionEngine` 支持 `DOCKER`（限制 `--cpus=2 --memory=2g --pids-limit=256`，挂载专属 Worktree）、`LOCAL_CLAUDE`（本机隔离 Worktree 跑 Claude CLI）、`MOCK`（压测与 CI 用，生成真实代码和真实 Diff 而不烧 Token）。
  * **非套壳的协议级掌控**：以 `--output-format stream-json --verbose` 启动，通过 UTF-8 stdin 传入 Prompt（避免多行/中文参数转义问题），逐行解析 NDJSON 抽取 `session_id`、`THINKING`、`TOOL_USE`、`TOOL_RESULT`、`usage`（input/output/cache tokens），实时落库并触发**单任务 Token 预算熔断**（实测 Run #3 触发 `166418/100000` 精准熔断）。

### 6. Redis Lua 原子限流 + 分布式并发槽位 + 跨节点 SSE 实时协同
* **核心文件**：
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisRateLimiter.java`
  * `agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/EventPublisherService.java`
  * `agentflow/agentflow-server/src/main/java/cn/agentflow/server/sse/SseBrokerService.java`
  * `agentflow/agentflow-server/src/main/java/cn/agentflow/server/sse/RedisEventSubscriberConfig.java`
* **面试讲解点**：
  * **Redis Lua 原子并发信号量**：基于 ZSET（member=`run:{id}`, score=过期时间戳），脚本先 `ZREMRANGEBYSCORE` 清理因 Worker 宕机残留的过期槽位，再判断 `ZCARD < maxConcurrentRuns`，单次网络往返保证原子性，避免死锁泄露。
  * **跨节点 SSE + 断线不丢消息**：Worker 写库 `af_agent_event` 后发布至 Redis Pub/Sub `agentflow:events:{projectId}`；Server 订阅后推送给所有在线浏览器 SSE 连接。前端重连时携带 `Last-Event-ID`，服务端从 MySQL 补发 `id > lastEventId` 的全部历史事件后再接入实时流。

### 7. HITL 代码审查、安全合并与 `--resume` 打回闭环
* **核心文件**：`agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java`
* **面试讲解点**：
  * **批准合并**：CAS 将 Run 状态从 `WAITING_APPROVAL` 推进到 `MERGING`（防重复点击并发合并），执行 `git merge --no-ff`；若发生代码冲突自动执行 `git merge --abort` 安全回滚并保留主分支干净；合并成功后记录 `merge_commit_sha`、清理 Worktree，并立即触发下游依赖该任务的 `PENDING_DEPS` 任务。
  * **打回重做**：写入审批审计表 `af_approval_log`，携带原 `branchName`、`claudeSessionId` 和 `reviewComment` 重新入队，让 Agent 基于已有上下文 `--resume` 在同一分支修复，无需从头返工。

---

## 四、 大厂面试官高频 10 连拷打与标准回答

### Q1：你底层调用了 Claude Code CLI，面试官可能会觉得这只是“套壳调命令行”，你的技术壁垒和后端价值在哪？
> **高分回答**：单机 Coding CLI 就像单机数据库，只能给一个人用，解决不了团队级生产的 6 个硬核问题：
> 1. **排期与依赖编排**（定时触发 + 跨任务 DAG 环检测与审批后解锁）；
> 2. **多 Agent 并发冲突隔离**（Git Worktree 独立分支 + Docker cgroups 资源限制）；
> 3. **分布式容错与防脑裂**（Disjob 分片 + CAS 租约 + Fencing Token + 孤儿容器回收）；
> 4. **协议级观测与治理**（解析 `stream-json` 拆解思考/工具轨迹、实时推送 SSE、Token 账本与超预算强杀熔断）；
> 5. **人机协同门禁（HITL）**（Diff 审阅、安全 Merge 回滚、携带 `session_id` 打回续改）；
> 6. **限流与并发配额**（Redis Lua 原子控制项目并发槽位与 RPM）。
> 这套“控制面与执行面分离”的思路，本质上和 Cursor Background Agents / Claude Code Cloud / Devin 的后端架构是一致的。

### Q2：为什么引入 Disjob？直接用 Spring `@Scheduled` + 分布式锁不行吗？
> **高分回答**：`@Scheduled` 在多实例部署时只能靠抢锁单点跑，无法把整点同时触发的 20 个重叠任务按节点算力动态切分并行；也没有异构分组隔离（控制面巡检和重负载容器执行混在一起会互相拖垮）。引入 Disjob 后，我直接复用了它的 **Supervisor/Worker 分离架构、Redis 注册中心、Worker Group 异构分组、`JobSplitter` 动态分片并行派发、以及 `onStop()` 生命周期回调**；同时没有把动态业务强耦合进 Disjob 静态表，而是“业务状态归 MySQL，算力分发归 Disjob”，并补齐了 Fencing Token 解决分布式脑裂。

### Q3：如果一个 Coding Worker 正在跑容器时发生长时间 GC（假死）或网络分区，租约被另一个 Worker 抢走了，旧 Worker 醒来后怎么防止它覆盖新结果？
> **高分回答**：这就是经典的**分布式租约脑裂**问题。我们引入了单调递增的 **Fencing Token（`af_run.lease_token`）**：
> 1. 每次 `claimLeaseCas` 抢占都会把 `lease_token = lease_token + 1`；
> 2. 旧 Worker 后台心跳续租校验 `WHERE id=? AND lease_token=#{myToken}`，一旦发现影响行数为 0 就立即感知租约丢失并主动 `docker rm -f` 终止本地容器；
> 3. 即便心跳还没来得及触发，旧 Worker 回写 `session_id` 或终态 `WAITING_APPROVAL` 时，SQL 同样强校验 `lease_token = #{myToken}`，数据库层直接拒绝脏写。

### Q4：如果两个任务并发改同一个文件的同一行，审批合并时冲突了怎么办？
> **高分回答**：开发阶段因为每个 Run 都在独立的 Git Worktree 分支上，并发开发 0 冲突；审批合并阶段我们对同一仓库加了细粒度互斥锁 `ReentrantLock`，执行 `git merge --no-ff`，一旦检测到非零退出（合并冲突），立即执行 `git merge --abort` 保持主分支 100% 干净，并将 Run 状态从 `MERGING` 回退到 `WAITING_APPROVAL` 返回冲突提示，由审批人点击「打回修改」让 Agent 在分支上解决冲突后再提审。

### Q5：为什么用 SSE + Redis Pub/Sub，而不用 WebSocket 或纯轮询？
> **高分回答**：排期协作和 Agent 日志流是典型的“**服务端高频单向推送 + 客户端低频 REST 指令**”场景，SSE 原生基于 HTTP/1.1，自带自动重连和标准 `Last-Event-ID` 头部，比 WebSocket 更轻量、对网关/代理更友好；引入 Redis Pub/Sub 是为了解决 **Worker 与 Server 分离及 Server 水平扩展** 时的跨进程消息扇出；搭配 MySQL `af_agent_event` 自增主键作为 `Last-Event-ID`，断网重连可无损补发漏掉的事件。

### Q6：Redis Lua 并发槽位如果 Worker 突然 `kill -9` 没执行 `finally` 释放怎么办？
> **高分回答**：不能用简单的 `INCR/DECR` 计数器（宕机会永久泄露名额）。我们用 **Redis ZSET** 存活跃 Run（member=`run:{id}`, score=过期毫秒时间戳），Lua 脚本在每次申请槽位前先原子执行 `ZREMRANGEBYSCORE key -inf nowMs` 自动剔除超时死亡的槽位，再检查 `ZCARD < maxSlots`；同时 `control-worker` 巡检回收过期租约时也会主动清理该槽位，双重兜底绝不泄露。

### Q7：如果要在真实大厂生产环境支撑上千并发，当前架构有哪些瓶颈？你会怎么演进？
> **高分回答**（展现架构视野）：
> 1. **容器冷启动与算力隔离**：从单机 Docker 演进为 **Kubernetes Pod / Firecracker MicroVM / gVisor** 强隔离沙箱池（预热 Warm Pool 降低冷启动延迟）；
> 2. **Git 仓库存储**：从本地目录 Worktree 演进为共享对象存储 / 远程 Git 仓库浅克隆 + 分布式缓存；
> 3. **事件流与审计存储**：高频 `af_agent_event` 改为 **Kafka 异步削峰 + ClickHouse / ES** 归档检索，减轻 MySQL 写入压力；
> 4. **多 Agent 协作与 MCP 接入**：在控制面引入 Planner → Coder → Reviewer 多角色子 DAG，并通过 MCP 协议挂载外部 CI/CD、监控与知识库工具。
