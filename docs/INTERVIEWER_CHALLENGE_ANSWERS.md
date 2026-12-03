# AgentFlow 72 题大厂面试官质疑 · 逐题诚实高分应答手册

> 对应问题清单：[INTERVIEWER_CHALLENGE_QUESTIONS.md](file:///d:/rilixiangmu01/AgentFlow/docs/INTERVIEWER_CHALLENGE_QUESTIONS.md)  
> 编写原则：严格区分 **「已实现」「已验证」「现状边界 / 未验证」「演进方案」**，不夸大、不编造未做实验、不把未来架构当成当前成果。  
> 本文所有涉及加固的代码均已在 2026-12-02 完成代码落地并通过 **15 个后端 JUnit 单测 + 3 个前端 Vitest 单测 + 100 任务脉冲真实 `kill -9` 混沌压测严格断言**。

---

## 一、个人贡献与技术选型（Q1–Q6）

### Q1 [P0] 个人贡献边界（Disjob 复用 vs 个人自研）
* **复用了 Disjob 的能力**：Redis 服务注册发现与节点心跳（`disjob-registry-redis`）、Supervisor 定时/手动触发调度（`sched_job`/`sched_instance`）、Worker 时间轮与动态分片投递（`JobExecutor` + `WorkerThreadPool`）。
* **个人完全自研的业务与控制面模块**（位于 `agentflow/` 4 个模块 + `agentflow-web/`）：
  1. 双数据源隔离与控制面配置：[AgentFlowCoreConfig.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/config/AgentFlowCoreConfig.java)
  2. 排期、乐观锁与项目行锁 DAG 校验：[ScheduleTaskService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ScheduleTaskService.java)、[DagValidator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/DagValidator.java)
  3. 250ms 事件驱动防抖触发桥：[DisjobEventDrivenTriggerBridge.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-server/src/main/java/cn/agentflow/server/disjob/DisjobEventDrivenTriggerBridge.java)
  4. 异构分片执行器：[CodingDispatchJobExecutor.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-worker/src/main/java/cn/agentflow/worker/executor/CodingDispatchJobExecutor.java)、[ControlReconciliationJobExecutor.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-worker/src/main/java/cn/agentflow/worker/executor/ControlReconciliationJobExecutor.java)
  5. 确定性代际 CAS 租约、Fencing Token、心跳自杀、流式预算/死循环熔断与兜底结算：[CodingRunOrchestrator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java)
  6. 先 CAS 后按代际清理回收、毒丸死信、`MERGING` 崩溃对账：[ReconciliationService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java)
  7. Git Worktree 隔离 + 看门狗分布式锁 + 审批合并事务：[GitWorktreeManager.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/GitWorktreeManager.java)、[RedisDistributedLock.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisDistributedLock.java)、[ApprovalService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java)
  8. 滑动窗口 RPM 与带代际所有权并发槽位：[RedisRateLimiter.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisRateLimiter.java)
  9. `afterCommit` 事件双写与分页去重 SSE：[EventPublisherService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/EventPublisherService.java)、[SseBrokerService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-server/src/main/java/cn/agentflow/server/sse/SseBrokerService.java)

### Q2 [P0] “源码级扩展”的表述纠偏
* **诚实纠偏（简历已同步修正）**：**没有修改 Disjob 内核源码**，而是把 Disjob 3.0.1 安装到本地仓库并在 `agentflow/` 子工程做**二次集成与扩展**（继承 `JobExecutor` 重写 `split/onStop`、直接调用 `JobManager.manualTriggerJob` 实现事件驱动、显式隔离双 `DataSource`/`TransactionManager`）。面试口述直接改为“基于开源调度框架做二次集成与控制面扩展”。

### Q3 [P0] 如何展示个人开发过程与 Git 提交记录
* **现状**：此前业务代码在本地迭代阶段尚未按特性整理成独立 Git 提交（上游历史停在 `springboot3` 分支）。
* **处理动作**：可按模块/里程碑整理清晰 Commit 历史（注意严格排除 `.env` 等密钥文件），同时保留本仓库中的架构文档、排障对比记录、18 个自动化单元测试和一键压测脚本作为可核查的工程证据。

### Q4 [P1] 为什么选 Disjob？取舍与维护成本
* **选型权衡**：若改用 Spring `@Scheduled` + DB 队列，需自研节点服务发现、分片路由、多节点防重调度、暂停/停止信号回调与调度轨迹审计；Disjob 轻量嵌入 Spring Boot 3 且支持异构 Worker 分组与动态 `split()`。
* **付出的维护成本**：需要维护 `disjob` 与 `agentflow` 双库与双数据源配置、理解 Disjob 参数约束（如 `scan-waiting-instance-period-ms >= 15000`、`collision_strategy`），以及在业务层额外建立一层独立状态机（见 Q13）。

### Q5 [P0] Claude Code CLI 与平台控制面的职责边界
* **来自 Claude Code CLI**：单任务内的 LLM 推理规划、上下文压缩、文件读写/命令执行工具调用循环、以及 `--output-format stream-json` 结构化流输出。
* **属于 AgentFlow 平台控制面**：多任务定时/周期排期、DAG 依赖门禁、跨节点分布式分片与租约防脑裂、Git Worktree 分支隔离与合并锁、多项目公平调度与限流、实时 Turn 级预算/工具死循环熔断、超时看门狗、跨进程强杀、HITL Diff 审批与审计账本。
* **替换 CLI 时哪些模块成立**：除 `AgentExecutionEngine` 启动命令组装和 `ClaudeStreamJsonParser` 协议适配器外，**其余 90%+ 控制面、调度、隔离、审批、SSE、限流模块全部无缝成立**（策略模式解耦）。

### Q6 [P1] 遇到过的最难问题与验证方式
* 可直接复盘 2 个真实定位修复的典型问题（见 [INTERVIEW_DEEP_DIVE_QA.md](file:///d:/rilixiangmu01/AgentFlow/docs/INTERVIEW_DEEP_DIVE_QA.md) Q9）：
  1. **流式多内容块重复计费导致真实 DeepSeek 正常任务被误熔断**：抓 `af_agent_event` 原文发现同一 `message.id` 在 `thinking`/`text`/`tool_use` 块重复携带 `usage` 且 `cache_read_input_tokens` 未按 0.1x 折算 → 改用 `message.id` 去重 + 缓存权重折算，复测 4/4 真实任务零误杀；
  2. **100 任务脉冲 + `kill -9` 混沌压测第 1 轮暴露出 RPM 误消耗 + Git 锁超时倒挂（6% 失败）**：查 MySQL `summary_output` 和 Worker 日志定位根因 → 修复限流序、Lua 防重入与锁 TTL/看门狗，复测第 2/3 轮 100/100 零失败。
* **如何验证 AI 协助的判断**：绝不盲信，必须走 **源码逐行核对 + 构造确定性失败单测（如 `CodingRunOrchestratorSafetyTest`）+ 真实数据库/日志证据复测**。

---

## 二、需求真实性与业务价值（Q7–Q12）

### Q7 [P0] 谁实际使用过这个系统？
* **诚实界定**：目前是**个人独立开发的工程原型与实验室场景验证项目**，尚未在外部生产团队长期大规模商用。
* **已证明的价值边界**：已在本机多进程集群跑通真实 DeepSeek API + Claude Code 端到端代码/文档开发与自动测试（如 `median` → `sample_variance` DAG 解锁、`kmeans` 生成 27/27 通过测试）、RBAC 审批流、以及 100 任务脉冲 + 真杀 Worker 故障自愈的工程可行性。

### Q8 [P0] 为什么需要排期日历？
* **解决的核心问题**：① 错峰利用夜间/低峰 API 额度与算力窗口（避免白天人机争抢并发槽位）；② 多人协作可视化看到“谁在什么时间窗口准备改动哪个项目仓库”及前后置 DAG 依赖关系，提前错开重叠改动；③ 统一承载一次性任务（ONCE）与周期性巡检/周报任务（CRON）。

### Q9 [P1] `scheduled_at` 与 `end_at` 的精确语义
* **当前已实现**：`scheduled_at` 是**最早可执行激活时间**（`scheduled_at <= NOW()` 由控制面巡检激活）；`end_at` 目前是**前端课程表展示窗口与 CRON 下一周期跨度计算依据**，**不是**执行硬截止时间（硬超时由 `agentflow.sandbox.timeout-seconds=600` 控制）。
* **演进方案**：若需支持“排期窗口过期即自动取消（Deadline SLA）”，可在 `af_schedule_task` 增加 `expire_policy`（`RUN_LATE` / `SKIP_EXPIRED`），在 `activateDueTasks` 与 `claimLeaseCas` 中校验 `NOW() <= end_at`。

### Q10 [P1] 为什么任务适合并行？如何处理语义冲突？
* **已实现**：适合并行的是**按模块/文档/脚本拆分的弱耦合任务**；Git Worktree 解决**文件系统与分支物理隔离**，强耦合任务通过 DAG `depends_on` 显式串行化（先合并上游再拉取下游分支）。
* **现状边界**：当前合并门禁依赖 `git merge --no-ff` 文本冲突检测 + 人工 Diff 审阅，**尚未实现**合并前自动跑全量集成测试（Merge Queue CI）。
* **演进方案**：引入类似 GitHub Merge Queue 的“合并前临时 rebase + 沙箱全量回归测试通过才准入主干”机制。

### Q11 [P1] Git Diff 的适用边界
* **已实现**：适合纯文本类工作空间产物（代码、单元测试、Markdown/LaTeX 文档、CSV/JSON 报告、SQL 迁移脚本）。
* **局限与演进**：对大二进制文件（PDF/模型权重/大数据集）需配合对象存储（S3/MinIO）存 artifact 链接+摘要预览；对数据库 DDL/外部 API 变更则不能靠 Git Diff 回滚，需引入 dry-run 计划预览与补偿事务（Saga）。

### Q12 [P0] 如何证明提升了实际产出？
* **诚实界定**：目前有实测的**系统级指标**（任务调度吞吐、故障自愈率、4 任务真实 DeepSeek 并发压缩墙钟耗时），**尚未**在多人真实研发团队中长期统计审批接受率、人工审查节省工时等业务 KPI。
* **已埋点/可观测基础**：系统已在 `af_usage`（Token/费用）、`af_approval_log`（通过/打回次数）、`af_run`（耗时与重试次数）落库，具备直接统计“一次通过率、平均打回轮次、单任务成本、端到端交付周期”的数据模型。

---

## 三、调度、实时性与公平性（Q13–Q18）

### Q13 [P0] 任务从创建到启动 Agent 的两层调度时序与重试关系
1. **业务创建**：`ScheduleTaskService.createTask` 写 `af_schedule_task (SCHEDULED)`；
2. **业务入队**：到点由 `ControlReconciliationJobExecutor`（或手动 `triggerNow`）幂等插入 `af_run (READY)`，发布 Redis 唤醒信号；
3. **框架派发**：`DisjobEventDrivenTriggerBridge` 250ms 防抖合并后调用 `JobManager.manualTriggerJob` 生成 `sched_instance` → `CodingDispatchJobExecutor.split()` 查 `READY` 分片并路由至多台 `coding-worker`；
4. **取得执行权**：Worker 在 `CodingRunOrchestrator` 通过并发槽位 + RPM + `claimLeaseCas` 抢占 `RUNNING` 租约后才真正启动 Agent。
* **两层重试隔离**：Disjob 的 `sched_job` 设 `retry_type=0`（框架层不重试，每次 `execute()` 对未抢到锁/跳过均返回 `SUCCESS`）；业务重试完全由 `af_run.attempt_no / max_attempts / next_retry_at` 单一控制面管理，**不会发生两层重试叠加雪崩**。

### Q14 [P1] `control-worker` 与 `coding-worker` 分组的隔离边界
* **已实现**：JVM 进程、Disjob 执行线程池与路由队列完全隔离，长耗时 Agent 任务不会占满控制巡检线程。
* **现状边界**：当前单机原型中两类 Worker 仍共享同一 MySQL、Redis、宿主机 CPU/磁盘。
* **演进方案**：生产环境将 `control-worker` 与 `coding-worker` 部署到独立 K8s NodePool，并为控制面配置独立 DB 连接池限额与只读从库分流。

### Q15 [P1] 250ms 合并触发的收益、牺牲与多 Server 语义
* **收益**：100 任务并发突发时把 100 次 `manualTriggerJob` 合并为极少数 Disjob 实例（实测 10 次中 9 次事件驱动），消除瞬时调度风暴。
* **牺牲**：单任务引入最多 250ms 延迟（相对分钟级 AI 任务可忽略）。
* **多 Server 重复触发与丢信号**：每台 Server 维护本地 `AtomicBoolean pending`（多 Server 各自触发一次最多多产生 1 个空分片，受 `claimLeaseCas` 保护完全幂等无副作用）；若信号丢失，30s 周期兜底 Cron 保证最终一致性。

### Q16 [P0] 预算耗尽项目会造成队首阻塞（Head-of-Line Blocking）吗？
* **已修复并单测验证**（[AfRunMapper.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfRunMapper.java#L24-L30) + [CodingRunOrchestrator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java#L75-L80)）：
  1. `findReadyRunIds` 改用 MySQL 8+ 窗口函数 `ROW_NUMBER() OVER (PARTITION BY project_id ORDER BY id ASC)` 按 `(rn ASC, id ASC)` **跨项目轮询公平采样**，单项目再多堆积也不会挤占其他项目的派发名额；
  2. 当某项目触发日预算上限时，立即对该 Run 调用 `runMapper.deferReadyRun(runId, 60)` 退避 60 秒，避免反复占分片空转（单测 `budgetExhaustedProjectDefersReadyRunToAvoidHeadOfLineSpin` 已通过）。

### Q17 [P1] Redis 唤醒信号里 `runId` 的定位
* **定位**：它不是可靠消息队列，而是**尽力而为的唤醒提示（Edge-triggered Hint）**；唯一事实来源是 MySQL `af_run (status='READY')`。
* **防饥饿**：`findReadyRunIds` 按跨项目 Round-Robin + 同项目 FIFO (`id ASC`) 扫描，结合每次槽位释放后唤醒 + 30s 兜底，保证任意可执行任务不会被永久阻塞。

### Q18 [P1] 资源已满时的背压策略
* **已实现**：四级背压——① `split(batchSize=20)` 限制单次派发扇出；② Disjob `WorkerThreadPool` 限制单节点线程数；③ Redis ZSET 项目级 `maxConcurrentRuns` + 滑动窗口 RPM；④ 槽位满立即快速返回 `skipped` 不占线程，并在 `finally` 槽位释放时精准唤醒。
* **演进方案**：大规模场景可在 `split()` 前按项目当前可用槽位做预过滤（或按项目维护 Redis 待执行队列），进一步减少无效分片 RPC。

---

## 四、CAS、租约与 Fencing Token（Q19–Q26）

### Q19 [P0] A `claim` 后停顿，B 接管，A 查库会读到 B 的新 `lease_token` 吗？
* **已彻底修复并单测验证**（[AfRunMapper.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfRunMapper.java#L66-L81) + [CodingRunOrchestrator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java#L85-L109)）：
  * 修改 `claimLeaseCas` SQL 强制校验 `AND version = #{expectedVersion} AND lease_token = #{expectedLeaseToken}`，成功（`affected == 1`）即在内存中**确定性绑定 `leaseToken = expectedLeaseToken + 1`**，**完全删除了 claim 后的二次 `findById` 读取**，从根源消灭代际错读。

### Q20 [P0] 租约过期但未回收前，旧 Worker 还能续租或写终态吗？
* **已彻底修复**（[AfRunMapper.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfRunMapper.java#L86-L120)）：
  * `renewLease`、`updateRuntimeContext`、`updateSessionIdWithFence`、`completeWithFence` **全部补齐 `AND status = 'RUNNING' AND lease_token = #{leaseToken} AND lease_until >= NOW()`**。只要数据库时钟越过 `lease_until`，即使控制面尚未回收，旧 Worker 的任何续租和终态回写都必然返回 `0` 行失败。

### Q21 [P0] 心跳连续抛出 DB 异常时 Worker 怎么处理？
* **已彻底修复并单测验证**（[CodingRunOrchestrator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java#L140-L165) + `heartbeatDbOutageTriggersLocalDeadlineSelfKillAndAbortsWriteback`）：
  * 心跳线程基于单调时钟 `System.nanoTime()` 记录 `lastRenewSuccessNanos`（初值为 claim 成功时刻）；
  * 无论抛出超时还是网络分区异常（“请求可能成功但没收到响应”），一旦距上次确认续租成功的时间逼近本地租约安全期限（`leaseDuration - safetyMargin`），Worker **强制自杀（`leaseLost=true` + `executionEngine.stopRun`）并放弃回写**。

### Q22 [P0] SQL 带 Fencing Token 为什么仍不能保证整个任务 Exactly-Once？
* **诚实认知**：Fencing Token 只能保护**接受并校验 token 的下游存储**（当前为 MySQL `af_run` 写操作、Redis 并发槽位与容器代际清理）；**外部不可撤销副作用（如已发出的 DeepSeek LLM 推理计费、非受控外部 API 调用）本质上是 At-Least-Once**。
* **已做缓解**：LLM 账本通过确定性幂等键 `run-<id>-att-<attemptNo>-final/partial` 按 attempt 审计防同一次执行重复入账；Git 改动隔离在独立分支且必须经人工审批合并，不会自动污染主干。

### Q23 [P0] 回收器先杀容器/释槽位再 CAS 的竞态问题
* **已彻底修复并单测验证**（[ReconciliationService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java#L130-L180) + `reclaimExpiredLeaseDoesNotKillContainerOrReleaseSlotWhenCasFails`）：
  * 严格反转顺序为 **先执行 DB CAS（带 `lease_token` 与 `lease_until < NOW()`）→ 仅当 `updated == 1` 才杀容器和释放并发槽位**；若 Worker 恰好在毫秒前续租成功，CAS 返回 `0`，控制器直接跳过，零误杀。

### Q24 [P0] 双控制器并发扫描是否会误杀新 attempt 容器？
* **已彻底修复并单测验证**（[AgentExecutionEngine.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/AgentExecutionEngine.java#L390-L420) + `reclaimExpiredLeaseCleansOnlyExactExpiredGenerationAfterCasWins`）：
  * 第一重：只有赢得 CAS 的那个控制器才会进入清理分支；
  * 第二重：`reclaimOrphanContainers(runId, expiredToken)` 同时过滤 `--filter label=agentflow.run_id=<runId>` **和** `--filter label=agentflow.lease_token=<expiredToken>`，绝不可能误杀新代际容器。

### Q25 [P0] 旧 attempt 的 `finally` 会不会误删新 attempt 的并发槽位？
* **已彻底修复并单测验证**（[RedisRateLimiter.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisRateLimiter.java#L85-L135)）：
  * ZSET member 升级为代际绑定标识 **`run:<runId>:t<leaseToken>`**，旧 attempt 在 `finally` 中只删除自己的 `t1` 成员，绝对碰不到新 attempt 的 `t2` 槽位。

### Q26 [P1] 时钟漂移与长任务槽位 TTL 过期
* **已实现**：MySQL 租约判断全程使用数据库服务端 `NOW()`（消除多 Worker 时钟偏差）；Worker 心跳每次续租成功同步调用 `rateLimiter.renewConcurrencySlot` 续期 Redis ZSET 槽位分数，避免长任务中途槽位过期导致并发突破上限。
* **边界**：Redis 槽位分数仍取 Worker `System.currentTimeMillis()`，极端跨机时钟大幅跳变时可升级为在 Lua 中调用 `redis.call('TIME')` 统一采用 Redis 服务端时钟。

---

## 五、状态机、幂等与 DAG 一致性（Q27–Q32）

### Q27 [P0] Task 与 Run 谁是事实来源？旧 Run 会覆盖 Task 吗？
* **事实来源**：每次执行的权威状态在 `af_run`，`af_schedule_task.status` 是指向 `current_run_id` 的聚合展示投影。
* **已修复**（[AfScheduleTaskMapper.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfScheduleTaskMapper.java#L62-L64)）：所有 Run 生命周期对 Task 的状态回写均改用 **`updateStatusIfCurrentRun` (`WHERE id=#{id} AND current_run_id=#{runId}`)**，旧 Run 永远无法覆盖新 Run 对应的 Task 状态。

### Q28 [P0] 取消一个已成功的历史 Run 会发生什么？
* **已彻底修复并单测验证**（[ApprovalService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java#L195-L212) + `cancelAlreadySucceededRunThrowsWithoutMutatingTaskOrBroadcastingKill`）：
  * `cancelRun` 强制校验 `runMapper.cancelRun(runId) == 1`，对已 `SUCCEEDED`/`FAILED`/`MERGING` 的历史 Run 直接抛异常拒绝，绝不篡改 Task 状态也不广播强杀信号。

### Q29 [P0] 双击“立即启动”会生成几个 Run？
* **已彻底修复并单测验证**（[ScheduleTaskService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ScheduleTaskService.java#L139-L160) + `triggerNowRejectsDuplicateActiveRunUnderProjectLock`）：
  * `triggerNow` 先对项目行加 `FOR UPDATE` 锁并校验 `runMapper.countActiveRunsByTaskId(taskId) > 0`，同一 Task 存在活跃 Run（`READY`/`RUNNING`/`WAITING_APPROVAL`/`MERGING`）时直接拒绝重复启动。

### Q30 [P0] 并发加边 A→B 与 B→A 的写偏斜（Write Skew）成环问题
* **已彻底修复**（[ScheduleTaskService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ScheduleTaskService.java#L41-L97)）：
  * 单行乐观锁 `version` 确实防不住跨行写偏斜；因此在 `createTask` 和修改依赖的 `updateTask` 事务内，先通过 **`projectMapper.lockByIdForUpdate(projectId)` 对所属项目行加排他锁**，把同项目内的 DAG 拓扑读写与 Kahn 环检测严格串行化，彻底杜绝并发成环。

### Q31 [P1] 上游失败/取消/删除时下游状态与执行快照
* **现状**：上游失败或取消时，下游停留在 `PENDING_DEPS` 等待人工决定（重试上游或取消下游）；删除上游任务目前尚未级联清理下游 `depends_on_json` 引用（属于已知边界）。
* **演进方案**：删除前校验是否存在未完成下游引用（拒绝删或强制解绑），并增加“上游终态失败 → 下游标记 `BLOCKED_BY_UPSTREAM`”的传播状态。

### Q32 [P1] CRON 周期任务审批后滚入下一周期，下游依赖的是哪一轮？
* **现状边界**：当前 `af_schedule_task` 将“任务定义”与“当前状态”合表，CRON 任务审批通过后状态会滚回 `SCHEDULED`，因此如果下游晚于重排时刻才扫描，会误判上游未完成。
* **演进方案**：将“任务模板（Schedule Definition）”与“每次触发实例（Schedule Instance / Batch）”拆表，DAG 依赖绑定到同一 `schedule_cycle_id` 或显式依赖上一轮 `AfRun` 成功记录。

---

## 六、Git 工作空间与审批合并（Q33–Q38）

### Q33 [P0] Git 已合并但写 DB `SUCCEEDED` 前宕机，停在 `MERGING` 怎么恢复？
* **已彻底修复并单测验证**（[ReconciliationService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java#L190-L234) + `reconcileStuckMergingRunsHandlesBothAlreadyMergedAndUnmergedCrashStates`）：
  * 控制面巡检新增 `reconcileStuckMergingRuns`：扫描超时停留在 `MERGING`（>90s）的 Run，用 **`git merge-base --is-ancestor <branch> <baseBranch>`** 作为幂等真相判定——若已合入主干则自动补齐 DB 为 `SUCCEEDED` 并补写审计日志；若未合入则安全回退为 `WAITING_APPROVAL` 允许重试。

### Q34 [P0] 审批写库部分失败与事务边界
* **已修复**（[ApprovalService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java#L112-L152)）：
  * **明确边界**：Git 合并与 MySQL 无法组成分布式 XA 原子事务，因此先做 Git 合并，再通过 **`TransactionTemplate`** 将所有后置 DB 写入（`af_run→SUCCEEDED`、`af_schedule_task→SUCCEEDED`、`af_approval_log` 插入、CRON 重排、`af_agent_event` 插入）收进**同一本地事务**（且规避了 `@Transactional` 同类自调用失效陷阱）；若该事务提交前宕机，由 Q33 的 `MERGING` 对账兜底。

### Q35 [P0] Git merge 耗时 45 秒、锁 TTL 30 秒，互斥还成立吗？
* **已彻底修复**（[RedisDistributedLock.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisDistributedLock.java#L75-L95)）：
  * 为分布式锁补齐了类 Redisson 的 **Lua Compare-and-Renew 看门狗续期线程**（每 `leaseTime/3` 自动续期），只要持锁线程存活，45 秒长合并锁绝不会提前过期；同时崩溃后仍按 TTL 自动释放不死锁。

### Q36 [P0] 同一 Run 重试复用 Worktree 与旧执行未停的并发风险
* **现状边界**：当前 `worktreeDir` 路径按 `project-{id}/run-{runId}` 命名，若旧 Worker 处于极端网络分区且尚未触发本地心跳自杀（最多存在几秒窗口），新旧 attempt 理论上可能短暂触碰同一 Worktree 目录。
* **演进方案**：将 Worktree 路径与分支按代际隔离为 `run-{runId}-t{leaseToken}`，彻底消除任何重试窗口的目录共享。

### Q37 [P1] 审批人看到的 Diff 与最终合并内容的一致性（TOCTOU）
* **现状**：进入 `WAITING_APPROVAL` 后正常流程不会再改动该分支，但**尚未**将审批时的分支 `head_commit_sha` 显式持久化校验。
* **演进方案**：在 `af_run` 落库 `head_commit_sha`，审批合并前在锁内断言 `git rev-parse <branch> == expectedSha`（且可选校验 `baseBranch` 未落后过多或强制重新验证测试）。

### Q38 [P0] 跨宿主机 Worker 漂移边界
* **诚实界定**：当前原型是**同机多进程集群共享本地 Git 仓库目录**，已验证同机多 Worker 故障漂移；**尚未实现**跨物理宿主机无共享磁盘的仓库与未提交改动同步。
* **演进方案**：生产环境改为每台 Worker 从远端 Git Server（GitLab/GitHub）按需 `clone/fetch` 并在每轮关键节点自动 `git push` 临时 checkpoint 分支；跨机漂移时新节点直接拉取远端 checkpoint 分支继续执行（未提交草稿以 checkpoint commit 持久化）。

---

## 七、执行引擎、隔离与进程管理（Q39–Q44）

### Q39 [P0] `AUTO` 模式降级宿主 CLI 时的隔离承诺变化
* **诚实界定**：`DOCKER` 模式提供容器级进程/文件系统/资源配额隔离；当本机 Docker Desktop 未开启降级为 `LOCAL_CLAUDE` 时，**Git Worktree 只提供工作目录与分支版本隔离，不提供操作系统安全沙箱隔离**（配合 `--dangerously-skip-permissions` 存在宿主文件系统与网络访问风险），**仅适用于本机受信任开发环境演示**。
* **生产要求**：生产环境必须显式配置 `agentflow.execution-mode=DOCKER`（禁止静默降级）。

### Q40 [P1] 非 root + CPU/内存/PID 限制的威胁模型边界
* **能防住**：Fork 炸弹（`--pids-limit=256`）、CPU/OOM 拖垮宿主机（`--cpus=2 --memory=2g`）、容器内提权。
* **当前未防住（生产演进项）**：容器内网络外传（需配置白名单 Egress Proxy，仅放行大模型 API 与内部镜像源）、磁盘写满（需 `--storage-opt size` 或限额 tmpfs/PVC）、恶意依赖供应链投毒（需离线/私服扫描）。

### Q41 [P0] 子进程静默卡死不吐日志时，600s 超时还能生效吗？
* **已彻底修复并实测单测验证**（[AgentExecutionEngine.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/AgentExecutionEngine.java#L204-L234)、[GitWorktreeManager.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/GitWorktreeManager.java#L209-L233) + `AgentExecutionEngineWatchdogTest`）：
  * 在 `runStreamingProcess` 和 `execGit` 中均引入独立非阻塞 **Watchdog 定时调度线程**（同时每 2s 轮询一次 `shouldStop`），即使子进程完全不输出任何字符阻塞在 `readLine()`，超时或取消后 Watchdog 会直接异步强杀进程树，打断阻塞 I/O。单测实测 20 秒静默挂起子进程在 2.5 秒内被精准终止。

### Q42 [P1] 取消后终止了哪些进程？
* **已实现**：Java 9+ `process.descendants().forEach(ProcessHandle::destroyForcibly)` 先自底向上强杀整个子进程树（解决 Windows `cmd.exe /c claude` 只杀父壳留孤儿进程问题），再杀父进程及 `docker rm -f <container>`。
* **边界**：若子进程已发起在途 HTTP 推理请求，大模型服务端可能在断连后仍结算该单轮已生成的 Token。

### Q43 [P0] Docker `--rm` 下 `--resume` 会话历史持久化问题
* **诚实界定**：当前已保存 `claude_session_id` 并在打回重跑时拼入 `--resume <session_id>`，在 `LOCAL_CLAUDE` 模式因复用本机 `~/.claude` 目录可直接续接；但 **`DOCKER --rm` 模式下容器销毁会丢失容器内 `~/.claude` 会话文件**，这是当前原型的一处明确边界。
* **演进方案**：Docker 启动时为每个项目/Run 挂载独立持久化卷 `-v <sessionRoot>/run-<id>:/home/agent/.claude`（或 K8s PVC），并结合租户目录权限隔离实现跨节点 `--resume`。

### Q44 [P1] 模式拼错误入 Mock 的风险与可观测性
* **已实现可观测**：每次执行在事件流中明确推送 `mode`（`DOCKER`/`LOCAL_CLAUDE`/`MOCK`）与模型名（`deepseek-chat (mock)`）。
* **改进点**：当前 `switch` 的 `default` 分支会落入 `MOCK`；生产上应在启动校验中对未知 `executionMode` 直接 fail-fast 报错，严禁配置拼错静默回退 Mock。

---

## 八、Token、限流与成本治理（Q45–Q49）

### Q45 [P0] 超预算强杀/取消收不到 `result` 时已消耗 Token 会漏记吗？
* **已彻底修复并单测验证**（[CodingRunOrchestrator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java#L285-L295) + `budgetCircuitBreakSettlesPartialStreamingUsageWithDeterministicRequestId`）：
  * 正常结束用确定性幂等键 `run-<runId>-att-<attemptNo>-final` 记账；
  * 若因超预算熔断、取消或异常退出未收到 `finalResult`，退出路径自动把流式累计的 `streamingRawInputTokens`/`streamingRawOutputTokens` 以确定性幂等键 `run-<runId>-att-<attemptNo>-partial` 兜底写入 `af_usage`，杜绝漏记与重复记账。

### Q46 [P0] 多 Run 同时通过执行前日预算检查会共同超额吗？
* **诚实界定**：当前日预算检查统计的是**已结算历史用量**，不含在途 Run 预占额度，属于**“尽力止损（Soft Quota）+ 单任务 Turn 级硬熔断”**；并发同时启动 N 个任务时，极端情况下可能超额 `N × 单任务上限`。
* **演进方案**：引入 Redis Lua **预算预占-结算模型（Reserve-Commit-Refund）**：启动前按单任务 `maxBudgetTokens` 原子扣减日额度，结束后按实际消耗退还差额。

### Q47 [P1] RPM 限制粒度
* **诚实界定**：当前 RPM 限制的是 **Run 启动频次**，不是单 Run 内部多轮 LLM API 调用频次。
* **演进方案**：若需精确防上游供应商 API 限频，应将所有沙箱的 `ANTHROPIC_BASE_URL` 统一指向平台自建的 **LLM Gateway 代理层**，在代理层按真实每次 HTTP 模型请求做令牌桶限频、计费与密钥托管。

### Q48 [P1] 限流算法精确语义
* **已升级修复**（[RedisRateLimiter.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisRateLimiter.java#L29-L43)）：
  * 已将原 60s 固定窗口 `INCR` 升级为 **真正的 Redis ZSET 滑动窗口 Lua 脚本**：先 `ZREMRANGEBYSCORE` 清理过期点，再判断 `ZCARD >= limit` 拒绝（**被拒绝请求不再写入、不污染计数**），通过才 `ZADD`；消除了固定窗口边界 2 倍突发与拒绝请求拉爆窗口的问题。

### Q49 [P1] 原始 Token、缓存 Token、等效预算与美元费用的关系
* **清晰区分**：**计量（Raw Input / Cache Read / Output Token）与计费/预算权重分离**——账本记录原始用量；Turn 级预算熔断按 DeepSeek 当前定价结构对 `cache_read_input_tokens` 折算 `0.1x` 防止误杀。
* **演进方案**：将各模型单价与缓存系数配置化并带 `pricing_version` 版本号入库，确保价格调整后历史账单仍可核对。

---

## 九、事件、SSE 与可靠通知（Q50–Q54）

### Q50 [P0] `afterCommit` 能否保证 MySQL 与 Redis 双写可靠？
* **诚实认知**：**不能！** `afterCommit` 只解决“避免事务未提交就被读到脏/空状态（可见性竞态）”，不能保证跨系统原子性（DB 提交后进程崩溃或 Redis 抖动仍会丢实时推送）。
* **当前兜底**：MySQL `af_agent_event` 是权威事实来源，前端定时刷新或断线重连携带 `Last-Event-ID` 会自动补齐；高可靠演进可引入 **Transactional Outbox 表 + 独立 Relay 轮询/CDC（Debezium）**。

### Q51 [P0] 断线超过 200 条事件怎么补齐？实时消息插队怎么处理？
* **已彻底修复并单测验证**（[SseBrokerService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-server/src/main/java/cn/agentflow/server/sse/SseBrokerService.java#L52-L184) + `SseBrokerServiceTest`）：
  * `subscribe` 改为 `while` **分页游标循环回放**（每页 200 条、安全上限 5000 条防 OOM）；
  * 引入单连接 `EmitterSession`：回放期间新到达的实时推送先进入有界内存缓冲队列，待 DB 追平后按 ID 排序合并并通过 `AtomicLong lastSentId` **严格去重单调发送（仅发 `id > lastSentId`）**，再切入直推模式。

### Q52 [P1] 自增 ID 与事务提交顺序的乱序（Gap）问题
* **深度认知**：MySQL InnoDB 自增主键在插入时分配、但提交有先后——事务 A 拿到 ID=100 晚提交，事务 B 的 ID=101 先提交推给客户端把游标推到 101，此后重连用 `id > 101` 确实可能跳过 100。
* **演进方案**：对强顺序要求的事件流，可引入“回看安全窗口（`lastEventId - lookback` + 客户端 ID Set 去重）”，或通过单分区有序日志（Kafka/Redis Stream 由单一消费写序号）生成严格提交序游标。

### Q53 [P1] 慢客户端与前端请求放大
* **现状**：后端发送异常自动剔除死连接；前端收到高频事件若每次全量拉取项目任务列表确实可能放大请求。
* **演进方案**：① 服务端为每个 SSE 会话配置独立有界队列，慢消费者满队列直接断开让其走 `Last-Event-ID` 批量追平；② 前端对 `TASK_UPDATED`/`STATUS` 刷新做 300ms 节流（throttle）且日志事件直接增量追加状态不触发列表全量请求。

### Q54 [P0] “毫秒级取消”的精确边界与兜底最晚延迟
* **精确口径**：Redis Pub/Sub 广播的是**跨进程取消信号到达（毫秒级）**；进程树真正退出的时间取决于子进程响应 `destroyForcibly` / `docker rm -f` 的 OS 开销（通常数百毫秒~数秒）。
* **兜底路径最晚生效时间**：即使 Pub/Sub 丢包且子进程静默无日志输出，**Watchdog 每 2 秒轮询 `stopCheck`** 会查库发现 `status='CANCELLED'` 并强杀进程树，最晚 **2 秒内**强制触发终止（不再需要等 20s 心跳）。

---

## 十、身份、授权与敏感信息（Q55–Q58）

### Q55 [P0] 认证、角色与对象级授权（IDOR）边界
* **已实现**：JWT 认证（未登录 401）+ 全局角色 RBAC（`ADMIN` 才可审批合并/打回，普通 `MEMBER` 调审批返回 403）。
* **现状边界**：当前定位为同一实验室/团队内共享工作空间，**尚未实现**“按项目成员表隔离的对象级授权（Object-level Authorization）”，普通成员理论上可通过枚举 `runId` 查看或取消同团队其他项目任务。
* **演进方案**：新增 `af_project_member(project_id, member_id, role)` 表，在 Service/拦截器层统一校验“当前用户必须是该 `projectId` 成员且具备对应操作权限（取消仅限创建者或项目管理员）”。

### Q56 [P1] `repoPath` 与镜像配置的安全边界
* **现状边界**：当前项目创建允许传入本地 `repoPath` 和 `sandboxImage`，且锁 key 基于 `Path.normalize()` 规范化（未解析 symlink `toRealPath()`），仅限内部受信任环境。
* **演进方案**：限制仅 `ADMIN` 可创建项目；`repoPath` 必须通过 `toRealPath()` 校验落于白名单根目录（禁止路径穿越与符号链接绕过）；`sandboxImage` 走白名单仓库前缀校验。

### Q57 [P1] 密钥、JWT 与日志敏感信息生命周期
* **已做防护**：`.env` 加入 `.gitignore` 绝不入库；Docker/CLI 密钥走环境变量不拼在命令行明文参数中；SSE 鉴权支持 Header/Query（注：浏览器原生 `EventSource` 不支持自定义 Header，URL 传 token 会留在访问日志里）。
* **演进方案**：生产环境将 API Key 托管在统一 LLM Gateway（沙箱内仅下发短时 scoped token，不直接暴露主密钥）；SSE 改为发放一次性短时 Ticket 或 HttpOnly Cookie，避免 JWT 出现在 URL 查询串中。

### Q58 [P1] 密码哈希与 JWT 失效机制
* **诚实界定**：当前配置中的默认 JWT 签名密钥与演示账号密码哈希仅用于本地零配置快速演示，且无状态 JWT 尚未接入黑名单/RefreshToken 吊销。
* **演进方案**：生产环境强制从 KMS/环境变量注入随机高强度密钥（缺失启动失败）、密码升级 BCrypt/Argon2 加盐哈希、结合 Redis 存 `tokenVersion` 实现改角色/禁用/登出即时失效。

---

## 十一、压测数字与实验可信度（Q59–Q66）

### Q59 [P0] “100 并发”的精确统计口径
* **严谨口径（简历已同步纠偏）**：**100 个跨 5 项目任务在 303ms 内并发脉冲提交**；受单项目 `maxConcurrentRuns=8` 限流约束，全局理论执行并发上限为 `5 × 8 = 40`，实测**峰值 39 个并发 `RUNNING`**（槽位饱和度 97.5%）。绝不混称“100 个容器同时运行”。

### Q60 [P0] “峰值 39”代表什么？
* **精确定义**：数据库 `af_run` 同一采样时刻处于 `RUNNING` 状态的记录数峰值（包含 Worktree 创建、Mock 模拟执行、Git commit 与 diff 提取全过程），在 Mock 模式下验证的是**调度控制面 + 锁竞争 + 真实 Git Worktree 并发能力**，不等价于 39 个真实 Docker 容器同时跑大模型。

### Q61 [P0] 100/100 进入 `WAITING_APPROVAL` 能证明什么、不能证明什么？
* **能证明**：高并发脉冲 + 节点强杀下，调度分片、CAS 租约、滑动窗口/槽位限流、分布式仓库锁、故障租约回收漂移、真实 Git Worktree 分支创建提交和 Diff 落库全链路 100% 稳定无丢单。
* **不能证明**：Mock 模式不等于真实大模型代码质量与真实测试运行；真实代码生成与测试验证由单独的 **DeepSeek API 端到端实测**（Task #1/#2 8/8 测试通过、Task #27 K-Means 27/27 测试通过、4 任务并发全通过）证明。

### Q62 [P0] “零丢失、零失败、零重复”的实测口径
* **精确口径**：100 个任务最终 100/100 处于 `WAITING_APPROVAL`（0 `FAILED`、0 遗漏在 `READY/RUNNING`），且每个任务仅生成 1 条 `af_run` 终态记录；被 `kill -9` 中断的任务以 `attempt_no=2, lease_token=2` 审计可查（说明它经历了 At-Least-Once 的故障重跑，而非宣称外部副作用零重复）。

### Q63 [P0] 真实 DeepSeek `2.35x` 加速比的基线说明
* **诚实口径（简历已同步修正）**：4 个混合任务并行总墙钟耗时 **48s**，4 个任务各自执行耗时之和为 **113s**，因此 `113 / 48 ≈ 2.35x` 是**基于并发各任务执行时长之和估算的串行上界加速比**（单轮实验，尚未做多轮独立串行对照实验以消除大模型服务端缓存/网络抖动误差）。

### Q64 [P0] 补位延迟 18s → 1s 的测量口径
* **诚实口径**：为单次 4 任务并发实测的前后对比观测值（起点：上一 Run 结束释放槽位写 `finished_at` 时间戳；终点：排队 Run 抢占写 `started_at` 时间戳，分别由 MySQL 秒级时间戳 `22:07:12 → 22:07:13` 观测）。其本质是证明“槽位释放触发事件唤醒”替代了“30s 周期兜底扫表”。

### Q65 [P0] 故障恢复时间的定义与参数敏感性
* **精确拆解**：故障恢复总时间 = **租约剩余有效期（实验中为演示快速自愈设为 `lease=15s`，默认配置为 `60s`） + 控制面扫描间隔（最晚 10s） + 首次故障退避（2s） + 重新派发执行耗时**。回答时明确给出公式和实验参数，不把 `lease=15s` 下的恢复时间偷换为默认 `60s` 环境的指标。

### Q66 [P0] 可复现性与脚本失败断言
* **已加固**（[test-100-chaos.ps1](file:///d:/rilixiangmu01/AgentFlow/scripts/test-100-chaos.ps1#L305-L319)）：
  * 压测脚本现在包含严格断言——若**未实际注入 `kill -9`**、**`OK != 100`**、**`FAILED > 0`**、或**未观测到 `attempt_no > 1` 故障漂移恢复**，脚本直接以非零退出码报错失败；同时所有配置参数（线程数 `12`、租约 `15s/5s`、模式 `MOCK`）均显式写在命令与文档中，支持在任意装有 JDK 17 / MySQL / Redis / Git 的机器复现。

---

## 十二、测试、交付与现场基础题（Q67–Q72）

### Q67 [P0] 核心并发与故障自动化测试覆盖
* **已补齐并全量通过（15 后端 JUnit + 3 前端 Vitest = 18/18）**：
  * [CodingRunOrchestratorSafetyTest.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/test/java/cn/agentflow/core/sandbox/CodingRunOrchestratorSafetyTest.java)：确定性 `leaseToken` 绑定、心跳 DB 异常触发本地期限自杀拒写、超预算熔断兜底结算部分用量、预算耗尽项目退避防队首阻塞；
  * [ReconciliationAndApprovalSafetyTest.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/test/java/cn/agentflow/core/service/ReconciliationAndApprovalSafetyTest.java)：CAS 失败不误杀容器/槽位、CAS 成功仅按旧代际清理、取消已成功 Run 拒绝且不改 Task、项目行锁防重复启动、`MERGING` 崩溃对账双分支；
  * [AgentExecutionEngineWatchdogTest.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/test/java/cn/agentflow/core/sandbox/AgentExecutionEngineWatchdogTest.java)：真实启动 20s 静默挂起子进程，验证看门狗在 2s 超时精准强杀；
  * [SseBrokerServiceTest.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-server/src/test/java/cn/agentflow/server/sse/SseBrokerServiceTest.java)：超过 200 条事件分页循环回放 + `lastSentId` 水位去重；
  * 原有 `DagValidatorTest`（3 用例）、`ClaudeStreamJsonParserTest`（1 用例）与前端 `App.test.tsx`（3 用例）。

### Q68 [P0] CI 工作流覆盖范围
* **已修复**：保留上游 Disjob 原始 `.github/workflows/build.yml` 不动，新增专属 CI 工作流 [.github/workflows/agentflow-ci.yml](file:///d:/rilixiangmu01/AgentFlow/.github/workflows/agentflow-ci.yml)，在 **JDK 17** 下执行 AgentFlow 全部后端单测与打包，并在 **Node 20** 下执行前端 Vitest 单测与 `tsc -b && vite build`。

### Q69 [P1] 工程可移植性
* **现状**：后端配置默认项已提供合理的相对/环境变量覆盖（`SPRING_DATASOURCE_URL`、`AGENTFLOW_WORKTREE_ROOT` 等），但部分本地演示脚本（如 `test-100-chaos.ps1`）包含本机 Windows 路径（`D:\mysql-9.5.0-winx64`）。
* **改进方向**：在脚本中优先读取 `PATH` 中的 `mysql`/`java` 并提供 `docker-compose.yml` 一键拉起基础设施，消除机器路径耦合。

### Q70 [P1] 现场手写 3 条核心条件更新 SQL（直接背熟！）
1. **领取租约（防双抢 + 确定性代际绑定）**：
```sql
UPDATE af_run
SET status = 'RUNNING', lease_token = lease_token + 1, lease_owner = #{workerId},
    lease_until = DATE_ADD(NOW(), INTERVAL #{leaseSeconds} SECOND),
    attempt_no = attempt_no + 1, next_retry_at = NULL,
    started_at = IFNULL(started_at, NOW()), version = version + 1
WHERE id = #{runId} AND status = 'READY'
  AND version = #{expectedVersion} AND lease_token = #{expectedLeaseToken};
```
2. **心跳续租（防过期续租 + 防旧代际续租）**：
```sql
UPDATE af_run
SET lease_until = DATE_ADD(NOW(), INTERVAL #{leaseSeconds} SECOND)
WHERE id = #{runId} AND status = 'RUNNING'
  AND lease_token = #{leaseToken} AND lease_until >= NOW();
```
3. **写终态（防假死僵尸回写）**：
```sql
UPDATE af_run
SET status = #{nextStatus}, diff_summary_json = #{diffSummaryJson},
    diff_content = #{diffContent}, summary_output = #{summaryOutput},
    container_id = NULL, finished_at = NOW(), version = version + 1
WHERE id = #{runId} AND status = 'RUNNING'
  AND lease_token = #{leaseToken} AND lease_until >= NOW();
```
* **异常处理语义**：影响行数 `= 0` 代表已失去执行权/被取消/被抢占 → 立即停止并回滚本地资源；唯一键冲突（`idempotency_key`）走 `INSERT IGNORE` 幂等查回；连接中断由心跳本地单调期限触发自杀。

### Q71 [P1] 线程与进程资源模型及故障传播
* **资源映射**：每台 `coding-worker` 含 `Disjob WorkerThreadPool`（执行线程）+ 每运行 Run 1 个守护心跳线程 + 共享 `processWatchdog` 线程（2 线程）+ 1 个 OS 子进程/Docker 容器；`agentflow-server` 含 Tomcat 请求线程 + SSE 异步连接 + 1 个 SSE 心跳线程。
* **Full GC / 线程池耗尽的首个受害者**：
  * **Full GC STW 超过租约时长**：心跳线程冻结 → 租约到期被控制面回收 → 醒来后心跳返回 `0`（或本地单调时钟超限）触发自杀，Fencing Token 保住数据一致；
  * **Worker 线程池耗尽**：新派发的 Disjob 分片排队甚至超时，但 `control-worker` 在独立 JVM 进程不受影响，控制巡检仍可正常回收超时任务。

### Q72 [P2] 任务量扩大 10 倍，先测什么？
* **方法论：先观测定位首个瓶颈，再对症扩容，绝不盲目堆中间件**：
  1. 查 **MySQL 慢查询与锁等待**（`findReadyRunIds` 窗口函数扫描耗时、同项目 `FOR UPDATE` 锁竞争、`af_agent_event` 高频写入 IOPS）；
  2. 查 **Redis 指标**（单仓库 `agentflow:lock:git:*` 平均等待时长与超时率、Lua 耗时）；
  3. 查 **Worker 宿主机监控**（磁盘 I/O 与 Git Worktree 创建耗时、Docker 容器启动耗时与内存水位）；
  4. 查 **上游大模型 API 429 限频率**（往往是真实业务扩大 10 倍时**最先撞到的外部硬瓶颈**）。
