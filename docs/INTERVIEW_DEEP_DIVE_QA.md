# AgentFlow 大厂 P7/P8 深度面试拷打与思考学习手册

> 本文档完整沉淀了针对 **AgentFlow（团队级分布式 AI Agent 协作排期与编排平台）** 的全部高频深度质疑、真实踩坑排障复盘、容量估算模型及生产级演进思考，供秋招复习、模拟面试与架构推演使用。

---

## 第一部分：大厂面试官 10 大灵魂拷打（含源码定位与满分应答）

### 问题 1：并发量看起来只有几十个，为什么需要引入分布式调度？单机线程池 / `@Scheduled` 不够吗？
* **面试官真实意图**：考察你是否懂 **“计算密集/长耗时沙箱并发”与“传统 Web QPS 并发”的本质区别**，排除为了凑简历关键词而过度设计。
* **核心容量估算（面试直接算给面试官听）**：
  * 传统 Web 接口：单请求耗时 10ms、占 1MB 内存，单机 8C16G 可扛数千 QPS。
  * **AI Agent 沙箱任务**：单任务耗时 **30 秒 ~ 15 分钟**，独占 **2 核 CPU + 2GB 内存 + 独立 Docker 容器 + 独立 Worktree 磁盘**（含编译、跑单测、跑实验脚本）。
  * 一台 8C16G 机器**顶天同时承载 3~4 个沙箱容器**；当 30~50 人团队（10 个项目）在夜间窗口并发触发 **30~50 个任务**时，就已经需要 **10~15 台 `coding-worker` 机器** 组成集群！
* **分布式调度的 4 个刚需**：
  1. **重算力水平扩容与分片**：把整点并发的重型沙箱均匀分片到多台物理机并行；
  2. **异构负载隔离**：轻量控制面（`agentflow-control`）与易 OOM 的沙箱执行面（`agentflow-coding`）物理隔离；
  3. **长任务跨机容错漂移**：某台 Worker OOM 或发版重启，必须靠租约回收自动漂移到健康机器续跑；
  4. **全局统一并发配额**：多台机器共享同一 API Key 与项目配额，必须通过 Redis Lua 跨节点原子控流。

---

### 问题 2：为什么要和“课程表/共享日历”结合？为什么代码、文档、实验任务都要统一走 Git Worktree？
* **面试官真实意图**：验证业务场景的合理性与抽象能力，防止“硬拼热点词”。
* **高分应答**：
  * **课程表排期的真实价值**：1）**算力与额度错峰**（把重任务排在夜间空闲时段并发跑）；2）**团队协作可见性**（类似会议室/测试环境预约表，一眼看清谁在哪个时段改哪个模块，减少人为冲突）。
  * **为什么统一用 Git Worktree 抽象工作空间**：研发与科研团队的知识资产（代码、实验脚本、Markdown/LaTeX 文档、评测报告）天然托管在 Git 仓库。以 **Workspace-as-Artifact + 独立分支隔离 + Diff 统一审计门禁** 抽象，零成本获得了并发隔离、版本追溯、在线 Diff 审查与原子回滚。
  * **扩展边界**：若未来要支持非文件类外部动作任务（如查数据库、发群通知），把 `WorkspaceProvider` 抽成可插拔策略接口即可。

---

### 问题 3：你的 Git Worktree 建在本地磁盘，那多台 `coding-worker` 跨机器怎么共享？Worker 1 挂了，Worker 2 怎么接管分支？
* **面试官真实意图**：一针见血拆穿**“单机多进程模拟分布式”与“真实跨机无状态分布式”的核心鸿沟——本地状态耦合（Local Statefulness）**。
* **对应源码**：`agentflow-core/.../sandbox/GitWorktreeManager.java`
* **高分应答（先坦诚边界，再给生产解法）**：
  * **诚实说明当前边界**：当前本地集群演示基于同宿主机共享目录（或挂载同一套 NFS 共享卷），因此多 Worker 与 Server 可直接访问本地 Git 对象库。
  * **真实跨机无状态生产演进**：将 **Git 状态外置到远端 Git Server（GitLab / Gitee）**——Worker 启动时在本地临时目录浅克隆（`git clone --depth=1`）签出 `agent/task-x-run-y`，阶段完成或退出前强制 `git push origin <branch>`；Server 审批时直接调 GitLab Merge API 合并。这样 Worker 彻底 **Stateless（无状态化）**，任意节点宕机后另一台机器拉远端分支 + `claude_session_id` 即可无缝续跑。

---

### 问题 4：Fencing Token (`lease_token`) 确实拦住了旧 Worker 写数据库，但在它发 SQL 之前，它容器里早就已经调了外部大模型 API 烧了钱，这怎么拦？
* **面试官真实意图**：测试你是否真正理解 **Fencing Token 的作用边界**（只能保护校验 Token 的下游资源，保护不了无校验的外部副作用）。
* **对应源码**：`agentflow-core/.../mapper/AfRunMapper.java`、`CodingRunOrchestrator.java`
* **高分应答（三道纵深防线）**：
  1. **权威真相零污染**：旧 Worker 修改的是隔离分支，回写 `WAITING_APPROVAL` 和 Diff 时被 SQL `WHERE lease_token = ?` 强拒绝，脏改动**绝不会进入审批流或主分支**；
  2. **尽早止损**：旧 Worker 后台每 20s 心跳续租一旦返回影响行数=0，立即感知丢锁并自杀强杀本地容器；控制面回收租约时也会按容器 Label 强杀孤儿容器；
  3. **彻底阻断外部副作用（生产演进）**：所有外部 LLM 与工具请求收口到统一 `ModelGateway` 代理层，请求头强透传 `(runId, lease_token)`，网关核验最新 Token，直接拒绝僵尸 Worker 的外部调用。

---

### 问题 5：事件驱动 `manualTriggerJob` 与 30s 兜底巡检撞车时，`SELECT id FROM af_run WHERE status='READY' LIMIT 50` 会不会重复分片下发？大积压时惊群空跑怎么办？
* **面试官真实意图**：考察高并发调度里的 **At-Least-Once 重复派发、惊群效应与队列化演进**。
* **对应源码**：`agentflow-worker/.../CodingDispatchJobExecutor.java`、`agentflow-server/.../DisjobEventDrivenTriggerBridge.java`
* **高分应答**：
  * **安全底线**：重复分片不会造成重复执行，因为 Worker 抢占前必须过原子 CAS（`WHERE id=? AND status='READY' AND version=?`），抢不到 1ms 跳过。
  * **低频降噪**：我们已在 Server 侧做了 **250ms 防抖合并**（瞬间 20 个触发合并为 1 次分片波次），并把兜底周期拉长至 30s。
  * **千级以上积压演进**：将分片扫描升级为 MySQL 8 的 **`SELECT ... FOR UPDATE SKIP LOCKED`** 在分片瞬间预占为 `DISPATCHING`（带短租约），或引入 **RocketMQ / Redis Stream** 消费组彻底消灭重复分片。

---

### 问题 6：容器里跑 Agent 加了 `--dangerously-skip-permissions` 且环境变量传入 `ANTHROPIC_API_KEY`，如果遭遇 Prompt 注入偷走密钥或攻击内网怎么办？
* **面试官真实意图**：**AI Agent 沙箱安全是 2025-2026 大厂必考红线！**
* **对应源码**：`deploy/sandbox/Dockerfile`、`AgentExecutionEngine.java`
* **高分应答**：
  * **当前已做的基础隔离**：非 root 用户 `agent`、仅挂载单一 Worktree 目录（看不到宿主机其他仓库与 `.env`）、Docker cgroups 限制 `--cpus=2 --memory=2g --pids-limit=256` 防 Fork 炸弹与打满宿主机。
  * **生产级安全加固方案（必答三件套）**：
    1. **密钥绝不进沙箱（Proxy Gateway 注入）**：容器内不放真实 API Key，只给绑死 `runId` 的短时效代理 Token；请求经宿主机 `ModelGateway` 验权、计费后再由网关注入真实 Key 转发模型厂商；
    2. **网络出向白名单**：容器默认 `--network=none`（彻底断网防数据外泄和内网横向探测），仅通过 Unix Socket / 白名单代理访问模型网关；
    3. **内核级强隔离**：用 **gVisor / Kata Containers / Firecracker MicroVM** 替换共享宿主机内核的普通 Docker，防止容器逃逸。

---

### 问题 7：调度底层（注册发现、RPC、时间轮）是你自己从零写的吗？为什么选用开源调度内核？
* **面试官真实意图**：试探诚信边界 + 考察技术选型与架构取舍意识。
* **高分应答**：
  * **坦诚清晰划定边界**：“底层的 Supervisor/Worker 心跳通信和基于 Redis 的服务注册发现没有重复造轮子，是基于开源调度内核（Disjob 3.0）源码仓做的二次扩展与多数据源隔离。”
  * **自然引回自己亲手攻克的硬核部分**：“但面向 AI Agent 的核心难题它并没有现成解法，所以我自己设计并实现了上层完整控制面：调度态与业务 DAG 解耦、250ms 事件驱动合并触发、CAS 租约 + Fencing Token 防脑裂、毒丸任务指数退避死信、Git Worktree 隔离、流式 Turn 级实时熔断、Redis Lua 并发信号量与 `afterCommit` + SSE 断线续传。”

---

### 问题 8：Redis Pub/Sub 是“发后即忘”不持久化的！用它广播 SSE 和跨进程强杀容器，丢消息了怎么办？
* **面试官真实意图**：考察中间件可靠性认知（防止把 Pub/Sub 当可靠 MQ 用）。
* **对应源码**：`EventPublisherService.java`、`SseBrokerService.java`、`WorkerKillSignalSubscriberConfig.java`
* **高分应答（双保险机制）**：
  * **SSE 广播不丢消息**：每条事件先持久化到 MySQL `af_agent_event`（自增 `id` 作 `Last-Event-ID`），**DB 事务 `afterCommit` 后**再发 Redis Pub/Sub 实时推流；客户端断连重连带 `Last-Event-ID` 自动从 MySQL 无损补发全部漏掉事件。
  * **跨进程强杀不丢指令**：`cancelRun` 先改 MySQL `af_run.status='CANCELLED'`（权威真相），Redis Pub/Sub 只是毫秒级快速路径；即使 Pub/Sub 丢包，Worker 的流式 `stopCheck` 与每 20s 一次的心跳 `renewLease`（校验 `status='RUNNING'`）也会兜底发现取消态并立即强杀容器。大规模生产可升级为 **Redis Stream / RocketMQ**。

---

### 问题 9：你的实时预算熔断和死循环防护，在真实大模型场景下踩过什么坑？怎么优化的？（真实排障杀手锏！）
* **面试官真实意图**：区分“照抄博客写代码”和“真跑过真实模型并定位过线上级 Bug”的候选人！
* **我们真实亲历的两个线上级 Bug 复盘（直接讲给面试官，杀伤力拉满！）**：
  1. **Bug 1：流式多内容块重复计费 + 缓存未折算导致正常任务被误熔断**
     * **现象**：实测 4 个真实 DeepSeek 任务并发时，预算设 30 万 Token，结果 3 个 20 行的简单任务跑到 23 秒就触发了 `323,128 / 300,000` 实时熔断被强杀！
     * **根因排查**：逐行检查 `af_agent_event` 和 Claude Code `stream-json` 协议发现：① 单轮 Turn 输出 `thinking` / `text` / `tool_use` 多个内容块时，每行都重复附带同一个 `message.id` 的相同 `usage` 导致重复累加 3~4 倍；② `cache_read_input_tokens` 占大头（~3万/轮），在 DeepSeek 定价里只有普通 input 的 1/10，1:1 计入预算严重失真。
     * **修复落地**：在 `ClaudeStreamJsonParser` 提取 `message.id`，在 `CodingRunOrchestrator` 用 `ConcurrentHashMap.newKeySet()` 按 `message.id` 去重，并对 `cache_read_input_tokens` 按 **0.1x 折算等效预算**（`rawIn + cacheCreate + cacheRead/10 + outTok`）；复测 4/4 任务全部零误杀通过！
     * **进一步演进**：对语义死循环（不报错但反复修改同一行），可叠加 `toolName + filePath + diffHash` 滑动窗口检测。
  2. **Bug 2：并发槽位释放后排队任务延迟 18 秒才补位**
     * **现象**：4 任务测试（项目并发上限=3）中，前 3 个在 25s 结束释放了 Redis ZSET 槽位，但第 4 个排队任务等到 43s（整整延迟 18 秒，等到了 30s 兜底巡检）才启动。
     * **修复落地**：在 `CodingRunOrchestrator` 的 `finally` 块释放 Redis 并发槽位后，立即检查 `READY` 队列非空并发送事件驱动唤醒信令 `publishDispatchSignal(0L)`。
     * **复测效果**：Run #43 在 `22:07:12` 释放槽位，排队中的 Run #40 在 **`22:07:13`（仅 1 秒！）** 立即被 `coding-worker:8083` 抢占启动，补位延迟从 **18s 优化至 1s**！
  3. **Bug 3：100 并发压测暴露出的 Redis RPM 令牌桶误消耗 & 竞态误释放槽位**
     * **现象**：第 1 轮 100 并发压测（5 项目 × 20 任务，每项目上限 120 RPM）中，后 24 个排队任务卡顿近 30 秒才继续执行，日志出现 `RPM limit exceeded (limit=120/min)`，总耗时被拉长至 `87.38s`。
     * **根因排查**：① `CodingRunOrchestrator` 先执行 `tryAcquireRpm()` 再执行 `tryAcquireConcurrencySlot()`，导致处于 `READY` 排队的任务在每次事件唤醒分片时虽未抢到并发槽位、却白白消耗了 RPM 配额；② `RedisRateLimiter` 的 Lua 并发槽位脚本允许同一 `runId` 重入返回 `1`，若两个 Worker 同时竞争同一 `runId`，CAS 失败方在回滚 `releaseConcurrencySlot` 时可能误删胜出方的活跃槽位。
     * **修复落地**：调换限流校验序为 **先抢并发槽位 → 再扣 RPM（超限即释放槽位）→ 再 CAS 抢租约**，并将 Lua 并发槽位脚本改为 `ZSCORE` 已存在即返回 `0`（拒绝并发重入）。
  4. **Bug 4：Worker 强杀瞬间叠加高并发建 Worktree 导致分布式仓库锁超时倒挂**
     * **现象**：第 1 轮 100 并发 + `kill -9` 混沌压测中，6/100 个任务报错 `获取分布式仓库锁超时: agentflow:lock:git:...` 失败。
     * **根因排查**：`GitWorktreeManager.prepareWorktree` 原锁参数为 `leaseTime=30s, waitTimeout=15s`（**等待时间小于锁 TTL**）。当某节点持锁创建 Worktree 瞬间被 `kill -9` 强杀后，锁需 30s 自动过期，而同仓库其余 7 个并发任务只等 15s 就必然超时报错。
     * **修复落地**：分析 `git worktree add` 单次耗时仅 0.5~1.5s，将参数调整为 **`leaseTime=12s, waitTimeout=35s`**（保证 `waitTimeout > leaseTime`），复测第 2 轮在中途强杀持 16 个在途任务的 Worker 后，依然实现 **100/100（0 失败）**！

---

### 问题 10：压测数据是真调大模型还是 Mock？性能瓶颈在哪里？
* **面试官真实意图**：核实简历数据水分 + 考察性能瓶颈定位能力。
* **高分应答（两套实测数据清清楚楚）**：
  * **真实大模型闭环实测（4 并发，DeepSeek API + Claude Code）**：同仓库 3 代码 + 1 文档任务，最大并发槽位=3，3 个同秒启动（`22:06:49`）、第 4 个在槽位释放后 **1s** 补位，双节点负载均衡 **2:2**，串行累计 113s 压缩至墙钟 **48s（2.35x 真实加速比）**，零 Git 冲突。
  * **极限并发与混沌压测（见下方第二部分实测报告）**：为隔离外部大模型限频/网络波动与费用，通过 `AgentExecutionEngine` 策略模式切换 `MOCK` 引擎（但仍 100% 真实走 Disjob 分片、CAS 租约、Redis Lua 限流、多项目真实 Git Worktree 建分支写文件生成 Diff、SSE 落库），并压测中途真杀 Worker 进程验证故障漂移。
  * **精准瓶颈分析**：单仓库极限并发瓶颈在于同一仓库的 `git worktree add` 必须过 Redis 分布式锁串行保护；跨多项目仓库并发时可随 Worker 数量线性扩容。

---

## 第二部分：压测与混沌工程实测档案

### 1. 真实 DeepSeek + Claude Code 并发实测（2026-12-01）
* 配置：2 台 `coding-worker`（8081 / 8083）+ 1 台 `control-worker`（8082），单项目 `maxConcurrentRuns = 3`
* 结果：4 个混合任务（3 代码 + 1 文档）全部 `WAITING_APPROVAL`（4/4 成功），双节点 2:2 均衡，槽位释放补位延迟 **1s**，并发加速比 **2.35x**（48s vs 113s 串行）。

### 2. 100 并发跨 5 项目 + 真实强杀 Worker（`kill -9`）混沌压测报告（2026-12-01）

* **压测脚本**：[test-100-chaos.ps1](file:///d:/rilixiangmu01/AgentFlow/scripts/test-100-chaos.ps1)（一键可复现）
* **集群拓扑与参数**：
  * `1` 台 `agentflow-server`（8080）+ `1` 台 `control-worker`（8082）+ `3` 台 `coding-worker`（8081 / 8083 / 8084，`process-thread-pool-size=12`，`lease=15s`，`renew=5s`）
  * **5 个独立 Git 项目仓库**（`Chaos-Benchmark-P1..P5`，单项目并发上限 `maxConcurrentRuns=8`，全局理论并发上限 `5 × 8 = 40`）
  * **瞬时脉冲**：100 个任务（每项目 20 个）通过并发 HTTP 脉冲在 **303 ms** 内同时触发；引擎切换为 `MOCK` 模式隔离外部 API 费用与限频，但 **100% 真实经过 Disjob 分片、CAS 租约、Redis Lua 限流/分布式锁、真实 `git worktree add` 写文件提交生成 Diff、MySQL/SSE 落库**。
* **混沌故障注入**：在压测第 `9.83s`（集群正以 **39 并发** 满载运行时），对持有 **16 个在途 `RUNNING` 任务** 的 `coding-worker:8084`（PID=43500）执行真实进程强杀（`Stop-Process -Force`，等价 Linux `kill -9`，绕过 JVM ShutdownHook）。

#### 前后两轮压测优化对比（真实暴露并解决 2 个高并发深水区 Bug）

| 观测维度 | 第 1 轮（优化前） | 第 2 轮（修复 RPM 误消耗 + Git 锁倒挂后） | 变化 / 结论 |
|---|---|---|---|
| **任务完成率** | `94 / 100`（6 例 Git 锁超时 `FAILED`） | **`100 / 100`（0 失败、0 丢失、0 重复）** | **成功率 94% → 100%** |
| **峰值并发活跃沙箱数**（理论上限 40） | `29` | **`39`（97.5% 槽位饱和率）** | **峰值并发 +34.5%** |
| **真实 `kill -9` 故障自愈** | 强杀时持 8 任务，4 例租约过期漂移成功 | **强杀时持 16 任务，15 例全部自动漂移恢复**（`attempt_no=2, lease_token=2`，由 8081/8083 接管完成；另 1 例及先前 3 例在强杀毫秒窗口前已落库完成） | **故障零丢单 100% 自愈** |
| **总墙钟耗时**（含 15s 崩溃租约超时窗口） | `87.38 s` | **`59.10 s`** | **耗时降低 32.4%** |
| **有效吞吐量** | `1.14 tasks/s` | **`1.69 tasks/s`** | **吞吐提升 +48.2%** |
| **排队延迟 P50 / P95 / P99** | `7s / 77s / 80s` | **`9s / 46s / 54s`** | **P95 长尾降低 40.3%** |
| **端到端耗时 P50 / P95 / P99** | `21s / 81s / 87s` | **`27s / 55s / 58s`** | **P99 降低 33.3%** |
| **Disjob 调度实例数（事件驱动占比）** | `42` 次（40 次事件驱动） | **`10` 次（9 次事件驱动 `run_type=4`）** | **无效重派减少 76.2%** |
| **存活节点最终负载均衡** | `8081: 41 / 8083: 38 / 8084: 21` | **`8081: 44 / 8083: 52 / 8084: 4(9.83s 被强杀)`** | **故障后流量平滑重平衡** |

> **面试怎么用这份报告？**
> 不要只背“我压测了 100 并发 100% 成功”，而是按 **「压测发现问题 → 定位根因 → 架构修复 → 复测数据对比」** 的四步法讲给面试官听（特别是 Bug 3 的“排队态误消耗 RPM + Lua 重入竞态误删槽位”和 Bug 4 的“`waitTimeout < leaseTime` 锁参数倒挂”），这是 P7/P8 面试官最看重的真实工程深度！

---

## 第三部分：面试前自检思考题（建议合上文档自己口述一遍）

1. 画出一次任务从“前端点击空白课格排期” → “到点激活” → “Disjob 分片” → “CAS 租约抢占” → “Worktree 隔离执行” → “流式事件推送 SSE” → “Diff 审批合并解锁下游”的**完整时序图**。
2. 如果 MySQL 挂了 10 秒恢复、或者 Redis 挂了 10 秒恢复，系统的各个模块分别会发生什么？会不会产生脏合并或永久死锁？
3. 如果面试官让你现场手写：
   * 防脑裂抢占与回写的两条核心 CAS SQL（含 `version` 与 `lease_token`）；
   * Redis ZSET + Lua 原子并发信号量脚本（如何防止 Worker 宕机导致槽位永久泄露）；
   * Kahn 拓扑排序检测 DAG 环的 Java 代码。
4. 为什么 `EventPublisherService` 要用 `TransactionSynchronizationManager.afterCommit()`？如果不用，会出现什么具体的线上 Bug？
