# AgentFlow 项目学习与秋招手册

> 如果你接触过 Redis 和 Spring Boot，但还不熟悉 MySQL、操作系统、网络或 Git，从 **3.0 零基础跟读** 开始。全书用同一件事举例：给登录接口补测试，审批合入后再更新接口文档。示例 ID 和手算时间均为假设值，涉及实验结果时以单独的测试记录为准。
>
> **第一遍**能画出任务从提交到审批的流程即可。**第二遍**再沿数据表和 Java 方法找证据。复习面试时，先用第 8.6 节的问题检查地基，再练第 8.5 节的简历追问。

---

## 目录
1. [一、项目简介](#一项目简介)
2. [二、简历写法（可直接复制 + 避坑红线）](#二简历写法可直接复制--避坑红线)
3. [三、从零理解后端基础](#三从零理解后端基础)
   - [零基础跟读](#30-零基础跟读)
4. [四、项目背景与架构演进史](#四项目背景与架构演进史)
5. [五、项目全流程深度拆解](#五项目全流程深度拆解)
   - [业务核查与修复](#54-业务核查与修复)
6. [六、项目中的各个部分核心知识点精讲（8 大核心模块）](#六项目中的各个部分核心知识点精讲8-大核心模块)
7. [七、核心数据库与源码逐行精读](#七核心数据库与源码逐行精读)
8. [八、高频面试问答、现场手写题与 7 天通关计划](#八高频面试问答现场手写题与-7-天通关计划)
   - [按简历原句追问](#85-按简历原句追问)
   - [基础口试与答案](#86-基础口试与答案)

---

## 一、项目简介

### 1.1 一句话说清 AgentFlow 是什么
**AgentFlow** 是一个**团队级分布式 AI Agent 协作排期与编排平台**。  
你可以把它想象成 **“给团队 AI 员工用的共享课程表 + 分布式任务调度中枢 + 隔离工作车间 + 人工审批门禁”**：
* 团队成员（组长、算法、后端）像在**大学课程表**上排课一样，把要交给 AI 做的任务（写代码模块、补单元测试、整理技术文档、跑实验数据分析、每周五自动巡检出周报等）排在共享周时间轴上，并可声明任务间的先后依赖（DAG）。
* 到点或手动启动时，符合条件的任务会生成 Run，可派发到不同 Worker 进程。Worker 为 Run 准备 Git 工作区，再按运行模式选择 Docker、本地 CLI 或 Mock 模拟执行。
* 执行过程中实时把 AI 的思考、工具调用轨迹通过 **SSE** 推送到团队网页看板，同时在协议层盯着 **Token 预算熔断、工具死循环熔断、超时看门狗** 防止烧钱跑飞。
* 正常执行路径在任务分支生成 Git Diff，进入待审批队列。管理员可以批准合入，之后才检查下游依赖，周期任务还会计算下一次时间。本地 CLI 与 Docker 模式提供的隔离条件不同，见零基础课 5。

### 1.2 技术栈全景表

| 层次 | 选型 | 在本项目中的具体用途 |
|---|---|---|
| **后端语言与框架** | Java 17 + Spring Boot 3.5.16 + MyBatis | 业务 API、控制面编排、Worker 执行引擎 |
| **任务编排与调度** | AgentFlow 业务编排与集成的调度运行时 | 业务侧决定哪些排期可执行，调度器触发作业并将候选 Run 投递给 Worker |
| **关系型数据库** | MySQL（业务库与调度库分开） | 业务库保存任务、执行、事件和审批。调度库保存触发及调度实例等记录。 |
| **缓存与协调中间件** | Redis 8（Lua + ZSET + Pub/Sub + SET NX） | 滑动窗口 RPM 限流、代际并发槽位信号量、看门狗分布式锁、事件/强杀/唤醒广播 |
| **工作空间隔离与沙箱** | Git Worktree + Docker（非 root/CPU/内存/PID 限额） | 同仓库多任务分支物理隔离、安全合并回滚、容器资源限制（本地无 Docker 演示时降级目录级 CLI） |
| **AI Agent 引擎** | Claude Code CLI (`stream-json`) + DeepSeek API | 单任务内规划、读写文件、运行单测（支持策略模式切换 `DOCKER` / `LOCAL_CLAUDE` / `MOCK`） |
| **实时推送与鉴权** | SSE (`SseEmitter` + `Last-Event-ID`) + JWT + RBAC | 网页端实时轨迹流与断线续传、成员登录鉴权与管理员审批权限控制 |
| **前端与测试 CI** | React + TypeScript + Tailwind + Vitest + JUnit 5 + GitHub Actions | 课程表周视图、Diff 审查、前后端自动化测试和可单独运行的 MySQL 并发回归 |

### 1.3 仓库模块地图（面试被问“代码在哪”直接脱口而出）

```text
AgentFlow/
├── sql/mysql-agentflow.sql           # 7 张业务表和调度配置的初始化脚本
├── .github/workflows/agentflow-ci.yml# 我们的专属 CI（JDK 17 后端单测 + Node 20 前端构建测试）
├── scripts/test-100-chaos.ps1        # 一键 100 任务脉冲 + 中途真实 kill -9 Worker 混沌压测脚本
├── docs/                             # 架构文档、简历指南、72 题质疑与应答手册、本学习手册
└── agentflow/                        # 项目业务代码和 Web 界面
    ├── agentflow-api/                # DTO（请求/响应对象）与业务状态枚举（TaskStatus/RunStatus/EventType）
    ├── agentflow-core/               # ★ 最核心大脑：Mapper(SQL)、Orchestrator、Reconciliation、Git、Redis、DAG
    ├── agentflow-worker/             # 执行节点进程（支持 --spring.profiles.active=control 或 coding 两种角色）
    ├── agentflow-server/             # 控制面 API、调度入口、事件触发桥、SSE 推送、JWT 鉴权
    └── agentflow-web/                # React 前端（登录页、课程表周网格、集群监控、Diff 审批抽屉）
```

### 1.4 从业务代码讲清个人贡献

把一次任务拆开讲。项目的业务代码负责创建排期、检查依赖、生成 Run、挑选候选、抢占租约、隔离执行和审批回写。定时作业触发、节点注册发现和分片投递通过项目集成的基础调度组件完成。面试可以重点讲清你实现的规则和接口，以及业务代码怎样接入这套基础能力。

例如，你可以说「我实现了到期扫描和项目级候选选择，用数据库条件更新决定哪个 Worker 真正获得执行权」。面试官问到节点发现和分片投递时，进一步区分自己编写的业务逻辑和调度组件提供的职责。 [派发执行器代码](../agentflow/agentflow-worker/src/main/java/cn/agentflow/worker/executor/CodingDispatchJobExecutor.java)

---

## 二、简历写法（可直接复制 + 避坑红线）

### 2.1 一页纸简历推荐版本（对标字节/阿里/腾讯标准术语，无自造词）

**AgentFlow — AI Agent 任务编排与审批原型**（个人项目 · 后端开发 · 2026.10 – 2026.12）  
**技术栈** `Java 17`、`Spring Boot 3`、`MyBatis`、`MySQL`、`Redis (Lua / ZSET / PubSub)`、`Docker`、`Git Worktree`、`SSE`、`React`

**项目简介**。面向 Git 仓库内的代码修改与文档生成，支持排期、前置依赖、独立分支执行和人工审批。业务代码实现 Task 与 Run 的状态推进和执行治理，集成调度组件提供作业触发、节点发现和分片投递。当前主要验证同机多进程运行。

* **分布式任务编排与故障恢复**。实现排期激活、依赖判断和执行候选选择，配合 Worker 分组、分片投递、事件唤醒和周期扫描。到期 Task 按游标分页，READY Run 用窗口函数在同批次内跨项目交错。使用 CAS 租约与代际校验支持失联后的任务接管。历史同机多进程 Mock 实验提交 100 个任务，中途强杀 Worker，记录 100 个进入待审批，数据库 `RUNNING` 采样峰值为 39。
* **运行配额与审批恢复**。用 Redis ZSET 和 Lua 实现 Run 启动速率检查、按租约令牌分配并发槽位，以带续期的仓库锁协调 Git 操作。利用 `MERGING` 中间态、`TransactionTemplate` 和定时对账，恢复 Git 已合并而数据库未完成回写的审批。
* **沙箱隔离与 Agent 运行时治理**。使用 Git Worktree 分支和具备资源限制的 Docker 执行任务。解析 `stream-json` 实现消息去重、运行中 Token 熔断和可观测用量的部分结算，以独立看门狗处理静默超时。历史真实模型小样本实验共提交 4 个任务，并发上限为 3，全部进入待审批的墙钟约 48 秒，各任务执行时长合计约 113 秒。
* **DAG 协同编排与实时审批闭环（HITL）**：用 **Kahn 拓扑排序**校验任务依赖，配合**项目行锁、乐观锁（HTTP 409）、JWT 与角色校验**处理协同排期和管理员合并审批。基于 **DB 事务 `afterCommit`、Redis Pub/Sub 和支持分页回放的 SSE**推送执行轨迹，支持 Diff 审批后解锁下游、CRON 周期滚动，以及打回时沿用原分支并传递评审意见。

> **简历逐句后端超详细拆解** + **10 组“自造词 → 业内标准术语”对照表** + **一页纸紧凑版**详见：[RESUME_AND_INTERVIEW_GUIDE.md](file:///d:/rilixiangmu01/AgentFlow/docs/RESUME_AND_INTERVIEW_GUIDE.md)

### 2.2 简历与口述 5 条“防穿帮红线”

| 千万别这样说（容易被 P8 一刀捅穿） | 应该这样精准表述（既专业又经得起深挖） |
|---|---|
| “整个调度内核都是我从零写的” | “我实现了排期激活、依赖校验、分片候选选择和执行恢复，用调度组件的扩展接口完成作业触发与派发。” |
| “我压测了 **100 并发容器同时跑大模型**” | “历史 Mock 试验突发提交 100 个任务，配置 40 个槽位，数据库 `RUNNING` 采样峰值 39。强杀 Worker 后，该轮记录 100 条待审。4 个真实模型任务是另一轮小样本试验。” |
| “用了 Redis **令牌桶** 限流” | “早期是固定窗口，审查后升级为 **Redis ZSET 滑动窗口 Lua 脚本**，先判断未超限再写入，被拒请求不污染窗口” |
| “我们实验室 **50 人生产使用了半年**” | “这是面向小型研发团队的工程原型，有代码、文档任务示例和本地多进程验证。使用人数、使用周期与交付数据以实际记录为准。” |
| “Docker 降级本地 CLI 也是**完全安全隔离**” | “Docker 提供容器级资源/进程隔离；本机未开 Docker 降级 `LOCAL_CLAUDE` 时仅保留 Git Worktree **目录与分支版本隔离**，生产必须强制 `execution-mode=DOCKER`” |

---

## 三、从零理解后端基础

主动跳过已经掌握的 Redis 和 Spring Boot 概念。先做 3.0 的手算题，能解释表里的每一列和一次状态变化之后，再看 3.1 至 3.8 的技术细节。

### 3.0 零基础跟读

**贯穿案例**。项目 `#7` 有两张任务卡。Task `#101` 给登录接口补测试，Task `#102` 在测试代码合入后更新接口文档。101 首次执行对应 Run `#501`。如果需要打回重做，原任务卡保留，另建 Run `#502`。后面一直沿用这些假设 ID。

| 先学哪些概念 | 学完能解释什么 |
|---|---|
| HTTP、JSON、Controller | 点「创建任务」后，哪部分负责接收请求，什么时候返回？ |
| MySQL、事务、DAG | 前置任务怎么查？两个成员同时修改计划时为什么需要保护？ |
| 进程、线程、租约 | 两个 Worker 收到同一个 Run，为什么只允许一个取得本代执行权？ |
| Git、Docker、会话文件 | Agent 写了哪些文件？审批看到的 Diff 来自哪里？换进程后还能拿到什么？ |
| NDJSON、SSE、JWT | 为什么执行日志能边跑边展示？前端如何识别自己的身份、用什么游标补历史？ |

#### 零基础课 1 · 点击创建后，数据如何从浏览器到数据库

**浏览器、服务进程、数据库是三个角色**。浏览器负责表单和展示。Java 后端进程监听一个地址和端口，接收请求并执行规则。MySQL 运行 SQL 并保存数据，后端进程重启后还能查询已经提交的排期。`localhost:8080` 与 `localhost:3306` 是同一台机器上的两个服务入口。端口不同表示入口不同，不能由此判断两边部署在不同机器。

**HTTP**规定浏览器怎样发请求、服务端怎样回响应。请求方法说明意图，路径定位业务对象，请求头附带数据类型或身份，请求体放具体内容。**JSON**只是请求和响应里使用的一种文本格式。`projectId` 放路径里，任务标题、提示词、计划时间放在请求体里。

下面把 API 请求写在纸上。`<登录令牌>` 是占位符，这个例子不需要实际发请求。

```http
POST /api/v1/projects/7/tasks HTTP/1.1
Host: localhost:8080
Content-Type: application/json
Authorization: Bearer <登录令牌>

{
  "title": "给登录接口补测试",
  "prompt": "补齐空密码和正常登录两个测试场景",
  "scheduleType": "ONCE",
  "scheduledAt": "2026-12-04T09:00:00",
  "endAt": "2026-12-04T10:00:00",
  "dependsOnTaskIds": [],
  "maxBudgetTokens": 20000
}
```

1. `ScheduleTaskController` 接收请求，把 JSON 转成 `CreateTaskRequest`。DTO 是给接口传数据用的 Java 对象，字段名应和接口契约对应。
2. `ScheduleTaskService` 检查项目、时间、Cron 和依赖。创建者由后端从登录身份决定。业务规则通过后，交给 Mapper 执行 SQL。
3. `AfScheduleTaskMapper` 把 Java 参数交给 MySQL。数据库会为新任务分配主键，业务层读回并返回任务数据。假设本次 ID 为 101，状态为 `SCHEDULED`。
4. 到期巡检或手动启动才尝试创建 `af_run`。创建接口已经返回时，Run 可能还没有出现，更没有 Git 提交。查询接口可读任务当前状态，SSE 用于接收随后的变更通知。

**第一次读 Java 方法签名。** 下面是业务层方法的实际签名。先只读输入和输出，进到方法体再找判断和写入。

```java
public AfScheduleTask createTask(Long projectId, CreateTaskRequest req)
```

| 看到的写法 | 用任务 101 怎么理解 |
|---|---|
| `AfScheduleTask` | 返回值的类型。调用成功后拿到一个任务对象，里面可以读取编号和状态。 |
| `Long projectId` | 一个整数编号。本例的值是 7。它来自 HTTP 路径。 |
| `CreateTaskRequest req` | 一个打包了请求字段的对象。本例可以从它取出标题和开始时间。 |
| `List<Long>` | 一个保存多项整数编号的列表。任务 101 没有前置任务时，示例里的列表为 `[]`。 |
| `throw ...` | 方法在这里因异常退出。接口如何返回 400 或 409，要继续看全局异常处理器。 |

你已经接触过 Spring Boot，可以先认出 `@PostMapping` 对应的接口入口。往下每走一层，只问“数据从哪来、传给了谁、哪里写入”。当 Mapper 执行 INSERT 时，数据库记录的生命周期和 Java 对象的生命周期就可以分别观察了。

| 状态或结果 | 读者该怎么理解 |
|---|---|
| 创建请求返回 200 | 这次创建成功，页面有一张排期卡。 |
| 编辑返回 400 | 请求参数或业务配置无效，例如结束时间早于开始时间。 |
| 编辑返回 409 | 操作与已有状态冲突，例如版本过旧。刷新当前数据后再判断是否重试。 |
| 任务进入 `WAITING_APPROVAL` | Worker 已有待审产物。人工批准合入和下游解锁仍是后续步骤。 |

**纸上自测**。如果请求回了 200，但列表暂时没出现 Run，是否能据此认定 Worker 故障？判断前先看任务是否到期、依赖是否已批准、是否已经生成 READY Run。这个例子里，确认 `SCHEDULED` 就说明创建阶段已经完成。 [Controller](../agentflow/agentflow-server/src/main/java/cn/agentflow/server/controller/ScheduleTaskController.java) · [排期 Service](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ScheduleTaskService.java)

#### 零基础课 2 · 先看懂数据库，才看得懂任务代码

这一课先认识名词，再手算几条 SQL。示例是假设数据，不是一次真实运行记录。
统一场景：项目 #7 中，任务 #101 是“给登录接口补测试”，任务 #102 是“更新接口说明”；#102 依赖 #101，Run #501 是 #101 的一次执行记录。

##### 表、行、列、SQL 各是什么

数据库用来保存需要长期记住的数据；MySQL 是本项目使用的数据库软件。表可以先理解成有固定列名的表格；行是一条记录，列是一类信息，字段是代码里常用的列称呼。
SQL 是向数据库表达“查什么、改什么”的语言，不是 Java 方法名。

| 名词 | 在场景里的意思 | 当前源码对应 |
|---|---|---|
| 项目 Project | 一组任务所属的工作空间，例：#7 | `af_project` 表 |
| 排期任务 Task | 要做什么、何时做、依赖谁，例：#101 | `af_schedule_task` 表 |
| 执行记录 Run | 任务的一次运行流程，例：#501 | `af_run` 表 |
| ID | 用来准确指认一条记录的编号 | 各表的 `id` 列 |
| 状态 status | 当前处在哪个业务阶段 | 任务表、Run 表各自的 `status` 列 |

下面只展示理解场景需要的列，真实表还有创建时间、版本等字段。
`version` 是记录的版本号；`lease_token` 先理解成领取资格的代际编号，稍后只作铺垫，不要求现在掌握。

| id | project_id | title | status | current_run_id | depends_on_json |
|---|---|---|---|---|---|
| 101 | 7 | 给登录接口补测试 | QUEUED | 501 | `[]` |
| 102 | 7 | 更新接口说明 | SCHEDULED | NULL | `[101]` |

| id | task_id | project_id | status | version | lease_token |
|---|---|---|---|---|---|
| 501 | 101 | 7 | READY | 0 | 0 |

第一张表说“任务 #101 已排入队列，当前关联 #501”；第二张表说“#501 还等待 Worker 领取”。
此处 QUEUED 表示任务已入队，SCHEDULED 表示等待排期，READY 表示执行记录可以被领取。
这里的 Worker 指执行任务的工作进程。任务状态和 Run 状态的词不同，不代表两条数据一定矛盾。
`NULL` 表示这里没有值，它不是数字 0，也不是空字符串。`[]` 是没有元素的列表，`[101]` 是 JSON 格式的列表，表示依赖任务 #101；此处不要求先学完整的 JSON 语法。

##### 主键与关联：名字相同不如编号可靠

主键是一张表中每条记录的唯一标识，不能重复，也不能为 NULL。本项目各表使用 `id` 作主键；两个任务可以标题相同，但不能在同一张任务表中都使用 `id=101`。
`af_run.task_id=101` 表示这个 Run 属于任务 #101；这是一种表间关联。
本项目 SQL 建表脚本没有为这些关联声明数据库外键，不能把“有 task_id”理解成数据库自动检查了引用。
关联是否合理，还要看业务代码怎样校验、删除和更新数据。
一个 Task 可以留下多个 Run；所以“任务编号”和“执行编号”必须分开。
当前实现中，租约过期后的自动恢复会复用原 Run 并增加 `attempt_no`；审批打回会建立新的 Run。
因此也不要把“发生一次重试”机械地理解成“必然插入一个新 Run”。

##### 手算查询：先找行，再挑列，再排顺序

```sql
SELECT id, title, status
FROM af_schedule_task
WHERE project_id = 7
ORDER BY id ASC;
```

`FROM` 指定表；`WHERE` 筛选符合条件的行；`SELECT` 指定返回哪些列。`ORDER BY id ASC` 表示按编号从小到大排列，所以上面的结果先是 #101，再是 #102。
没有 `ORDER BY` 时，不应依赖数据库“刚好返回”的行顺序。

```sql
SELECT id, title FROM af_schedule_task
WHERE project_id = 7 AND current_run_id IS NULL;
```

手算结果只有 #102。查询 NULL 要写 `IS NULL`，不能照着普通数字比较写成 `= NULL`。
`AND` 表示两个条件都要满足。若另一项目也有未执行任务，它仍会被 `project_id=7` 排除。

```sql
SELECT id FROM af_schedule_task
WHERE status IN ('SCHEDULED', 'PENDING_DEPS')
  AND scheduled_at <= NOW()
ORDER BY scheduled_at ASC, id ASC LIMIT 2;
```

这条语句接近当前到期扫描：只取已经到点、仍待排期或待依赖的任务，最多返回两条。
`NOW()` 是数据库当前时间；`LIMIT 2` 限制返回行数，不表示数据库只检查过两行。
相同预约时间再按 ID 排序，才能明确谁在前；当前实现还会继续按时间与 ID 的游标向后分页。游标就是“上一页看到哪里”的位置，不是把已经跳过的行数当作位置。

##### 插入、更新、删除：它们会改变事实

`INSERT` 增加记录，`UPDATE` 修改记录，`DELETE` 删除记录；`SELECT` 用来查询。
下面是教学用的局部更新，不要直接对正在使用的数据库执行：

```sql
UPDATE af_run SET status = 'RUNNING', version = version + 1
WHERE id = 501 AND status = 'READY' AND version = 0;
```

从示例初始值手算：符合条件的行有一条，因此状态变成 RUNNING，版本由 0 变为 1。
原样执行第二次时，没有行同时满足这些条件，受影响行数为 0；“没有改到”也是业务需要检查的结果。
这种“条件仍成立才修改”的思路叫 CAS，即比较后交换；这里通过一条条件 UPDATE 实现。
当前 `claimLeaseCas` 还检查预期 `lease_token`，设置持有者与到期时间、增加代际编号与尝试次数。上面故意省略这些字段，只讲条件更新；它不是可替代当前领取租约代码的完整 SQL。

##### 索引：帮助定位记录，不负责理解业务

索引可以先理解成数据库维护的查找目录；普通索引帮助查询，唯一索引还约束非空键值不能重复。

| 本项目中的例子 | 要解决的查找或约束 |
|---|---|
| 任务表主键 `id` | 按任务编号定位记录 |
| 任务表索引 `(project_id, scheduled_at)` | 查询某项目的排期，按时间缩小范围 |
| Run 表唯一索引 `idempotency_key` | 相同幂等键不能产生两条执行记录 |
| Run 表索引 `(status, lease_until)` | 查找运行中且租约过期的记录 |

幂等键是“把同一业务请求认作同一次”的标识；它不是任何两次执行都共用的固定任务编号。
复合索引是按多个列组织的索引，通常要结合前导列和实际查询条件判断是否合适。索引不是越多越好：新增或修改记录时，数据库也需要维护相关目录。
大表是否真正用上了合适索引，要看 `EXPLAIN` 执行计划；看到索引名字不能直接宣称查询很快。

##### 本课自测与解析

**题 1：#501 的 task_id 是 101，这是否说明任务 #101 就等于 Run #501？**
解析：不等于。101 指工作要求和排期，501 指一次执行流程；同一任务可关联不同 Run。

**题 2：原样执行上面的条件 UPDATE 两次，为什么第二次不能再次领取？**
解析：第一次已把状态和版本改变，第二次的 WHERE 不再成立；关键是检查影响行数，不是先查后无条件改。

**题 3：有唯一幂等键，是否就能保证代码文件只被修改一次？**
解析：不能。唯一索引约束的是数据库记录；文件写入还需要自己的所有权与并发保护。

#### 零基础课 3 · 事务与 DAG：让几条记录共同遵守业务规则

先记住：事务处理“一组数据库操作如何提交”，DAG 表达“哪些任务必须先完成”。本课继续用同一组项目、任务和 Run，先看正常流程，再看两个请求同时到来。

##### 事务、提交、回滚与锁

事务把一组数据库操作作为一个整体处理；提交 COMMIT 表示确认这些修改，回滚 ROLLBACK 表示撤销本事务未提交的修改。
例如，记录 Run 审批成功、更新关联任务、插入审批日志，通常希望同成同败。
现在把时间推进到审批阶段：假设 #501 已进入 MERGING，任务 #101 仍关联 #501。
下面省略日志列等细节，只演示事务边界和当前 Run 校验：

```sql
START TRANSACTION;
UPDATE af_run SET status = 'SUCCEEDED'
WHERE id = 501 AND status = 'MERGING';
UPDATE af_schedule_task SET status = 'SUCCEEDED'
WHERE id = 101 AND current_run_id = 501;
COMMIT;
```

如果第二步报错，应由调用方让事务回滚，不能忽略异常后继续提交；影响行数为 0 则需要另行判断其业务含义。
当前正常审批和已合并恢复使用业务事务组织数据库终态、任务与审批记录；周期排期还有下一期重排逻辑。
Git 是记录代码版本的工具，merge 表示合并代码分支。它是数据库外的动作，数据库 ROLLBACK 不能自动撤销 Git 合并；这也是代码需要 MERGING 恢复对账的原因。
行锁表示事务在某些记录上取得排他修改资格；其他竞争事务可能需要等待，它不是整张表必然都被锁住。

##### RC 与 RR：两次普通查询能否看见别人刚提交的数据

RC 是读已提交；在 MySQL InnoDB 中，普通一致性 SELECT 每次读取时取得相应的已提交数据视图。
RR 是可重复读；同一事务中的普通一致性读取通常沿用首次此类读取建立的快照。
快照是读取时使用的数据视图，不是 Java 在内存中完整复制了数据库。
下面假设使用显式事务，且这些都是普通 SELECT，没有 `FOR UPDATE`：

| 步骤 | 事务 A | 事务 B |
|---|---|---|
| 1 | 开始事务，查 #101 状态，得到 SCHEDULED | 尚未修改 |
| 2 | 等待 | 把 #101 改为 QUEUED，然后提交 |
| 3 | 同一事务再次查 #101 状态 | 已结束 |

手算：A 在 RC 下第二次可读到 QUEUED；在上述 RR 快照条件下仍读到 SCHEDULED。
这不表示 RR 下所有查询都只能看到旧值：`SELECT ... FOR UPDATE` 是锁定读取，规则与普通快照读不同。
也不要把 RC 理解成“没有锁”，或把 RR 理解成“任何并发业务问题都自动消失”。

当前编辑、手动触发、删除等入口显式使用 RC，并在项目行加锁后重新读取任务和依赖图。项目锁用 `SELECT ... FOR UPDATE`；取得项目锁不代表先前的普通 RR 快照会自动刷新。
这里先理解为什么要协调“锁的范围”和“重新读取的可见性”，完整隔离级别细节可以以后再学。

##### DAG：把“先补测试，再写说明”画成有向图

图由节点和边组成。这里节点是任务，箭头表示执行前后约束。有向图的边有方向；无环表示沿箭头一直走，不会又绕回原来的节点。
DAG 是有向无环图；本场景的边写作 `#101 → #102`，意为 #102 必须等 #101。
在数据库里，边保存在后者的依赖列表：任务 #102 的 `depends_on_json` 是 `[101]`。

入度是指向一个节点的边数。用最简单的拓扑排序手算：

| 节点 | 初始入度 | 可以先拿出来吗 |
|---|---|---|
| #101 | 0 | 可以，没有前序 |
| #102 | 1 | 暂时不可以 |

先拿出 #101，删除它指向 #102 的边，#102 的入度降为 0，再拿出 #102。
所有节点都能这样拿完，说明这张图不存在环；当前 `DagValidator` 使用的就是这类 Kahn 算法。
如果又配置“#101 依赖 #102”，两者入度都为 1，没有起点，就形成互相等待的环。

##### 图合法，还不等于任务现在可以运行

“不成环”检查配置是否合理；“前序成功”检查运行条件是否满足，不能混为同一次校验。
当前代码要求依赖任务的状态为 SUCCEEDED；Agent 进程结束、代码进入待审批，都不等于前序已经成功。因此 #101 等待审批时，已到点的 #102 应继续等待，审批合并成功后才具备放行条件。
这里用 ONCE 单次任务解释；周期任务把哪一期成功对应到哪一期依赖，是另一个需要明确的产品规则。

单条记录的 version 也保护不了整张图：A 修改 #101 的依赖，B 修改 #102 的依赖，各自版本可能都正确。
若两人都按旧图校验，再分别加上相反方向的边，最终仍可能成环，这类现象称为写偏斜。
项目行锁让同项目的相关修改排队；配合锁后读取，后一个请求才能基于前一个已提交结果重新校验。
这说明保护范围要覆盖业务规则：单行版本解决单行冲突，项目级协调维护跨任务规则。

##### CAS 与租约，只先建立两层直觉

CAS 回答“数据库里的条件是否仍允许我领取”；租约回答“我取得的执行资格到什么时候有效”。例如 Worker 领取 #501 后需要续租；若失联导致租约过期，控制流程才有条件尝试回收。
递增的 `lease_token` 用来区分新旧执行代际，但只有实际检查这个 token 的写入才受到保护。
数据库条件更新不会自动让旧进程停下来，也不会自动禁止它修改文件；后面的执行治理章节再展开。

##### 本课自测与解析

**题 1：A 第一次普通查询后，B 提交了修改；A 在同一个 RR 事务里第二次普通查询一定读到新值吗？**
解析：不一定。在本课设定的快照读取条件下仍见旧值；不能把“别人提交了”直接等同于“我的快照更新了”。

**题 2：#101 的代码已经生成，但状态是 WAITING_APPROVAL，#102 能因为图没有环而立刻运行吗？**
解析：不能。图合法与依赖完成是两道条件；本例的单次前序任务需要进入 `SUCCEEDED`，周期前序的有效时间见 5.4 节。

**题 3：#101 与 #102 各自都有 version，为什么还需要项目行锁？**
解析：两次修改可能落在不同任务行上，行版本互不冲突；但合起来却破坏整张图的无环约束。

**题 4：数据库事务回滚后，已经成功执行的 Git merge 会一并撤销吗？**
解析：不会。数据库事务不管理 Git 的文件与提交；需要依靠明确的中间状态、幂等判断和恢复流程协调。

#### 零基础课 4 · 进程、线程、租约和接管

**进程**是操作系统正在运行的程序实例，通常有自己的内存空间。分别启动两份 Worker Java 程序，就有两个进程。它们可以在同一台主机，也可以在不同主机。**线程**是进程内部的执行线，同一进程的线程能共享 Java 对象。`synchronized` 约束的是同一个 JVM 内参与同一把锁的线程。两个 Worker 进程都要竞争 Run `#501`，需要由共同访问的 MySQL 等协调资源来裁决。

一次执行里可以同时看到三类工作。Worker 主线程推进业务流程，心跳线程按时间更新租约，Agent 子进程运行实际命令并产生输出。Java 通过管道读取子进程的输出。`readLine()` 会等到完整的一行、流结束或报错。进程卡住又没有新输出时，主读取线程可以一直等着，因此超时检查要由独立看门狗推动。

| 规则 | 用 Run 501 想象一次实际动作 |
|---|---|
| 领取 | A 和 B 都看到 `READY`，都试着改成 `RUNNING`。数据库条件更新只让一个请求成功。 |
| 租约 | 假设 A 获得 60 秒许可。A 继续工作时按间隔续期，记录当前允许它工作到什么时候。 |
| 代际 | A 这次使用 token 1。租约回收后，B 可以领取 token 2。token 属于这次领取，不能在恢复后重新查一个数字就视为自己的。 |
| 围栏校验 | 完成 SQL 同时检查运行状态、token 和有效期。A 用 token 1 回写时，即使 Run ID 正确也无法替 B 写终态。 |
| 资源清理 | 回收器先争取数据库状态变更，再按旧代际清理容器和并发槽，避免清到 B 的资源。 |

**把故障画出来**。在假设时间轴上，A 在 `t=0` 领取 token 1，在 `t=20` 续租成功，租约更新为 `t=80`。随后 A 暂停，巡检在 `t=85` 发现已过期，CAS 回收成功。B 在 `t=90` 领取 token 2。A 在 `t=100` 恢复后仍只能带 token 1 写结果，因此更新影响行数为 0。实际接管还会受到巡检间隔、退避和空闲 Worker 等影响。

**先区分两种时间**。MySQL 用自己的时间判断租约记录是否过期。Java 的 `System.nanoTime()` 适合计算进程内过去了多久，不能读成几点几分，也不能用来比较两台主机的绝对时间。项目把本地间隔检查和数据库校验结合起来。线程暂停期间 Java 代码无法主动运行，最终的写入仍应由接收它的资源校验。

**纸上自测**。A 的终态 SQL 被拒绝，能否推出模型请求只发过一次？不能。旧进程可能在失去租约前已经发出请求，模型供应商不会因为本地 SQL 的失败撤销本次消耗。同理，Git 文件与数据库有不同的写入路径。测试接管时要分别观察数据状态、容器退出、产物和计费。 [执行编排器](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java) · [Run SQL](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfRunMapper.java)

#### 零基础课 5 · 代码放在哪里：Git、Worktree、Docker 与会话恢复

这一课沿用一个假设案例：项目 `7` 的任务 `101` 是“给登录接口补测试”，第一次执行叫 `Run 501`。这些编号只是例子，不需要在真实系统创建任务。

**先区分六个词：文件夹、仓库、提交、分支、工作区、差异。**

| 名词 | 从零理解 | 放进本例 |
|---|---|---|
| 仓库 repository | 文件及其版本历史；Git 用对象和引用管理历史 | 保存登录接口与测试代码的项目 |
| 提交 commit | 一份可以通过哈希找到的版本快照，并记录父提交 | “补上空密码测试”的一次提交 |
| 分支 branch | 指向某个提交的可移动名字 | `main` 与 `agent/task-101-run-501` |
| 工作区 working tree | 硬盘上可以实际打开、编辑的文件 | Worker 正在修改的测试文件 |
| Git Worktree | 同一仓库关联的另一套工作目录，通常检出另一分支 | `project-7/run-501` 目录 |
| Diff | 两个版本的差异说明，不是另存的一份完整项目 | 新增哪几行测试、删除哪几行旧代码 |

`git add` 先把选中的改动放入“暂存区”；`git commit` 再把暂存内容记录为提交。改了文件但未提交，分支的提交位置还没有变化。提交到本地也不等于推送到远程服务器。

**用三个字母手算一次提交历史。**

```text
A：已有登录接口，main 与任务分支都指向 A
A--B：任务分支新增空密码测试，任务分支指向 B，main 仍指向 A
A--C：与此同时，main 新增了接口说明，main 指向 C
```

此时本项目执行的 `git diff main...agent/task-101-run-501`，比较的是共同祖先 `A` 与任务分支 `B`。三个点表示“从共同祖先看任务分支改了什么”；不能把它简单念成“当前两个目录逐文件比较”。

若 `B` 新增 4 行测试、删除 1 行旧断言，Diff 统计是 `+4/-1`；它不能证明 4 行都正确，也不能证明测试实际运行过。

**为什么分支还要配一个 Worktree？**

只有两个分支名字、却只有一个工作目录时，切换分支会让同一目录的文件随之变化。两个进程同时使用这个目录，就可能看到彼此切换后的内容。

Worktree 给 `Run 501` 一个独立目录，让另一个 Run 可以在另一目录编辑。它共享仓库对象与引用，不是重新下载一整份历史；本项目也为正常新 Run 创建独立分支。

它解决的是工作文件的并发干扰；两个任务对接口语义作出不兼容修改，即使分别写在不同文件，也仍可能产生逻辑冲突。

**小实验：只在新建临时仓库里观察快照与 Diff。**

以下命令由读者手动运行，不会在项目仓库执行，也不连接远程。`$lessonRoot` 含随机编号，后续所有写入只指向这个新目录；保留目录即可，无需清理命令。

```powershell
$lessonRoot = Join-Path ([IO.Path]::GetTempPath()) ("agentflow-git-" + [guid]::NewGuid().ToString("N"))
$lessonRepo = Join-Path $lessonRoot 'repo'
$lessonRun = Join-Path $lessonRoot 'run-501'
New-Item -ItemType Directory -Path $lessonRoot | Out-Null
git init -b main $lessonRepo
Set-Content -LiteralPath (Join-Path $lessonRepo 'login.txt') -Value 'password required'
git -C $lessonRepo add login.txt
git -C $lessonRepo -c user.name=Study -c user.email=study@example.invalid commit -m 'base login rule'
git -C $lessonRepo worktree add -b agent/task-101-run-501 $lessonRun main
Set-Content -LiteralPath (Join-Path $lessonRun 'login-test.txt') -Value 'empty password must be rejected'
git -C $lessonRun status --short
git -C $lessonRun add login-test.txt
git -C $lessonRun -c user.name=Study -c user.email=study@example.invalid commit -m 'add empty password test note'
git -C $lessonRepo worktree list
git -C $lessonRepo log --graph --oneline --all
git -C $lessonRepo diff --stat main...agent/task-101-run-501
git -C $lessonRepo diff main...agent/task-101-run-501
```

这里故意只写了一份测试说明，没有运行登录接口测试。预期能看到两个工作目录、任务分支比 `main` 多一次提交、Diff 中新增一个文件。这样把“Git 机制能工作”与“业务测试已通过”分开验证。

**人工批准后，合并又做了什么？**

`git merge` 把任务分支的历史纳入目标分支。本项目使用 `--no-ff`，即使可以快进也保留一份合并提交，用于记录这次审批合并。

Git 若不能自动拼合文本，便报告冲突；项目会尝试 `git merge --abort` 返回合并前状态。若 Git 合并退出码为零，只说明 Git 完成了合并，验收仍需要看测试和接口行为。

**Docker：镜像是启动模板，容器是一次运行实例。**

镜像包含文件系统层和启动配置，例如系统工具、Git、CLI。`docker run` 从镜像创建并启动容器；同一镜像可以启动多个独立容器。容器不是 Git 分支，也不是完整虚拟机。

本项目把 `Run 501` 的宿主 Worktree 绑定挂载到容器的 `/workspace`。两条路径看到同一批文件：容器写入测试文件，宿主对应目录也会变化；挂载不会自动复制出另一份备份。

参数可以这样读：`--cpus=2` 约束 CPU 使用额度，`--memory=2g` 约束容器内存，`--pids-limit=256` 限制进程/线程数量。它们约束资源使用，不证明代码正确，也不自动形成网络白名单。

当前命令使用 `--rm`，容器退出后删除容器本身；挂载在宿主上的 Worktree 文件仍在，未挂载的容器可写层内容不能据此保留。`AUTO` 还可能选择宿主 `LOCAL_CLAUDE`，因此不能把每次执行都称为 Docker 隔离。

**Claude session 与 session ID：历史内容和检索号码不是一回事。**

session 包含对话消息、工具调用和结果；session ID 是标识这份历史的号码。数据库保存 ID，好比保存文件名，不能因此推导出文件内容也已保存。

任务 `101` 被打回时，项目会创建新的 Run，传递原分支、评审意见与 session ID。Git 分支负责代码历史，CLI 会话文件负责对话历史，两者需要分别考虑恢复。

当前 Docker 命令只挂载 Worktree，没有显式持久化 CLI 的家目录会话文件；容器又使用 `--rm`，所以不能保证新容器仅凭 `--resume <ID>` 就恢复原对话。[CLI 会话存储说明](https://code.claude.com/docs/en/how-claude-code-works)

**源码跳读：带着三个问题看，不必先理解所有框架注解。**

1. 看 [GitWorktreeManager](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/GitWorktreeManager.java) 的 `prepareWorktree`、`commitAllChangesIfAny`、`extractDiff`、`mergeBranch`：分别找目录名、提交命令、三个点、合并参数。
2. 看 [AgentExecutionEngine](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/AgentExecutionEngine.java) 的 `resolveMode`、`executeInDocker`：分别圈出模式选择、挂载、资源上限与 `--rm`。
3. 看 [ApprovalService](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java) 的 `rejectAndRequeue`：确认传给新 Run 的是哪些字段，代码分支与会话历史各由谁负责。

**自测与答案。**

- 问：提交测试文件后，`main` 一定已经改变吗？答：没有。任务分支可以前进，`main` 要到合并时才纳入这些历史。
- 问：删除容器后，挂载的测试文件与容器内未挂载的会话文件都会保留吗？答：Worktree 文件保留；未持久化的会话文件没有同等保证。
- 问：两个 Worktree 的改动能无冲突合并，是否等于功能兼容？答：不等于；文本可以拼合，接口行为仍可能相互矛盾。

#### 零基础课 6 · 消息怎么到页面：逐行 JSON、SSE、JWT 与权限

继续跟踪项目 `7`、任务 `101`、`Run 501`。先把两段通信分开：CLI 向 Worker 输出执行消息；Server 再向浏览器推送项目事件。它们使用不同的报文格式。

**NDJSON：一行一个 JSON，换行是记录边界。**

普通 JSON 文档可以跨很多行排版；NDJSON 则要求每个完整 JSON 记录占一行。接收方可以拿到第一行就解析，不必等整个任务结束，也不需要先把全部记录包成一个大数组。

下面是两个用于理解格式的精简记录，分别表示 CLI 初始化会话、请求一个写文件工具；字段只保留本课需要的部分。

```json
{"type":"system","subtype":"init","session_id":"session-demo-501"}
{"type":"assistant","message":{"id":"msg-1","content":[{"type":"tool_use","name":"Write","input":{"file_path":"login-test.txt"}}]}}
```

每一行独立可解析；若消息文本内包含换行，要在 JSON 字符串里写成转义的 `\n`，不能直接把一条记录截成两条物理行。

本项目的执行引擎用 `BufferedReader.readLine()` 取行，再交给 `ClaudeStreamJsonParser.parseLine()`。解析器提取 session ID、工具调用、工具结果与用量，并转换成平台自己的结构化事件。

一次 `assistant` 消息可以含多个内容块，因此“收到一行”不一定等于“只发生一个工具调用”。同一个消息 ID 也可能在流中再次出现，预算统计需要看消息身份，不能只按行数相加。

遇到非 JSON 输出或解析失败，当前解析器可转为截断的 `SYSTEM` 文本事件；看到一条日志，不代表它已被可靠识别成工具调用或用量记录。

**SSE：浏览器发起一个请求，服务器持续向它写事件。**

用户创建任务、批准合并等操作仍走普通 HTTP 接口；SSE 连接用于服务器向页面持续通知变化。本例订阅地址形如 `/api/v1/projects/7/events`，可收到项目 7 下多个任务的事件。

一条教学用 SSE 报文如下；最后的空行表示这一事件结束。`data` 里是 JSON，而外层的 `id:`、`event:` 是 SSE 的协议字段。

```text
id: 910
event: TOOL_USE
data: {"id":910,"projectId":7,"taskId":101,"runId":501,"seq":4,"eventType":"TOOL_USE","payload":{"tool":"Write"}}

```

`910` 是事件表生成的事件 ID，用于项目事件流的恢复游标；`501` 是 Run ID；`4` 是这个 Run 内的 `seq`。三个号码回答的问题不同，不能拿 `seq=4` 充当项目流的恢复位置。

事件表的 ID 还可能被其他项目使用。例如项目 7 的事件是 `910、912、915`，中间号码不连续，不足以说明项目 7 丢了消息。

**手算游标：重连以后从哪儿接着读？**

假设页面最后接收的是 `910`，断线期间项目 7 又产生 `912、915`。重连携带 `Last-Event-ID: 910`，查询条件是“项目为 7，且 ID 大于 910”，按 ID 升序取得后续记录。

当前控制器也接受 `lastEventId` 查询参数；请求头与查询参数同时存在时，优先使用请求头。服务端每页取 200 条、一次最多回放 5000 条，并在回放期间暂存实时事件。

假设实时缓存里也有 `915`，随后还有 `918`，回放已把发送水位推进到 `915`：`sendIfNewer` 会跳过重复 `915`，继续发送 `918`，水位变成 `918`。

这说明当前连接按 ID 抑制重复；它不证明所有事件都到过。若较小 ID 的记录更晚提交并到达，已前进的水位也可能跳过它；ID 分配顺序不等于事务提交顺序。

心跳是类似 `:heartbeat` 的注释，用于维持连接。心跳不是任务进度，也不是新的业务事件游标；页面收到心跳不能据此判断 `Run 501` 已执行成功。

**为什么“有数据库回放”仍不等于“任何情况下都不丢”？**

平台先把事件写进 MySQL，再借助 Redis 的发布订阅把通知传给各 Server。发布订阅可以理解为“向当前在线的订阅者广播”，这里没有逐条消费确认与持久重试队列。

`afterCommit` 表示数据库事务提交后才广播，避免页面先收到事件却查不到尚未提交的数据。如果提交后广播失败，当前代码记录日志；一直在线的浏览器不会因此自动触发断线回放。

此外，回放最多 5000 条、实时缓冲最多 2000 条。初学时应分别描述“数据库里有记录”“连接推送过”“页面处理完成”，不要把这三步统称为可靠送达。

**JWT：先证明你是谁，再判断你能做什么。**

JWT 常见形式是 `header.payload.signature`。payload 可以带用户 ID、角色与过期时间；编码不等于加密，不应把真实密码或密钥放进它的可读内容。

签名用于让服务器检查内容是否被篡改。本项目以 HS256 计算并验证签名，再检查过期时间；仅把 payload 解码出来看见 `role=ADMIN`，并不算完成验证。

浏览器通常通过 `Authorization: Bearer <登录后取得的令牌>` 携带身份。这里不需要填写真实令牌，也不需要为了读代码调用任何线上接口。

认证 authentication 回答“这是哪个用户”；授权 authorization 回答“这个用户能否批准 Run 501、能否访问项目 7”。登录成功解决前一个问题，后一个问题仍需要业务规则。

当前拦截器把认证后的用户放进请求线程的 `AuthContext`，请求结束后清理；`RunController.approveRun` 再检查全局 `ADMIN` 角色，并从登录上下文设置审批人 ID，避免让前端任填审批人。

当前不能据此声称有完整项目成员权限：批准合并的 ADMIN 判断不是“属于项目 7”的判断，其他查询、取消等入口也需要分别检查。只在页面隐藏按钮，无法阻止直接构造 HTTP 请求。

**源码跳读：沿着一条消息和一次请求读。**

1. [ClaudeStreamJsonParser](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/ClaudeStreamJsonParser.java)：从 `parseLine` 的 `system`、`assistant`、`user`、`result` 四个分支认识输入形状；先跳过用量公式。
2. [EventPublisherService](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/EventPublisherService.java)：看 `insert`、`afterCommit`、`convertAndSend` 的先后顺序；再看广播失败时做了什么。
3. [SseBrokerService](../agentflow/agentflow-server/src/main/java/cn/agentflow/server/sse/SseBrokerService.java)：看 `subscribe` 的分页，再看 `EmitterSession.sendIfNewer` 如何使用水位，而不是只读类注释。
4. [JwtAuthInterceptor](../agentflow/agentflow-server/src/main/java/cn/agentflow/server/auth/JwtAuthInterceptor.java) 与 [RunController](../agentflow/agentflow-server/src/main/java/cn/agentflow/server/controller/RunController.java)：前者判断能否认出用户，后者的 `approveRun` 判断角色是否能合并。

**自测与答案。**

- 问：一行 NDJSON 就是一条 SSE 吗？答：不是。CLI 输出经解析、落库和转换后才形成平台事件，传输格式与处理阶段不同。
- 问：回放后水位为 915，又收到 915 和 918，该发哪一个？答：当前实现跳过 915，发送 918；不能由此推出更小 ID 的晚到记录已补齐。
- 问：收到 401 与 403 分别说明什么？答：通常分别表示认证未通过与权限不足；本项目权限异常响应还应结合全局异常处理器核对。
- 问：有有效 JWT 的普通成员可以批准任意 Run 吗？答：当前批准接口要求 ADMIN；但“是否属于这个项目”是另一个需要单独实现与验证的授权问题。

#### 零基础课 7 · 第一次读源码，从一个输入找一个输出

第一次学习可以只开四个文件，沿 `POST /api/v1/projects/7/tasks` 向下读。先找入口把请求转成什么 Java 对象，再记录它如何变成一条数据库记录。找到 `createTask` 返回前就可以停下来。下一次再沿相同的 Task ID 去找生成 Run 的地方。

```powershell
# 在仓库根目录用 PowerShell 搜索，只读取代码
rg -n 'createTask\(' agentflow/agentflow-server agentflow/agentflow-core -g '*.java'
rg -n 'activateDueTasks\(|enqueueRunForTask\(' agentflow -g '*.java'
rg -n 'claimLeaseCas\(|completeWithFence\(' agentflow/agentflow-core -g '*.java'
rg -n 'approveAndMerge\(' agentflow -g '*.java'
```

对每个命中的**定义处**回答四件事。调用者是谁？读哪张表？要满足什么条件才写状态？写完后谁接手？例如 `claimLeaseCas` 执行影响行数为 0 时，Worker 应当把这次竞争视作失败并停止启动该 Run 的引擎。这比只记住 `CAS` 三个字更有用。

**最后用四种证据练习核对**。

1. 单元测试可以用假 Mapper 走分支，适合检查「旧状态有没有被错误更新」。它不能直接说明 MySQL 的索引计划或事务可见性。
2. MySQL 集成测试用两个真实事务观察行锁和快照，适合证明「拿到锁后读取到了什么」。默认单测和这种按配置启用的用例应分别识别。
3. Mock 执行只模拟 Agent 输出并生成示例产物，仍可验证调度、Worker 接管和待审批路径。真实模型及容器使用另行验证。
4. 手工验收能核对管理员看到的 Diff、审核后的主分支和下游状态。`WAITING_APPROVAL`、主分支合入、业务验收是三个时间点。

自测时，用一句话告诉同学「这一条测试验证了哪一步，还需要什么证据」。一时说不清就回到对应入口，把数据库状态和屏幕显示分开读。详细命令与回归测试清单见 7.3。

### 3.1 Spring Boot 核心：IOC、代理与 `@Transactional` 的大坑
1. **IOC / DI（依赖注入）**：Spring 帮你创建对象（加了 `@Service` / `@Component` / `@Configuration` 的类叫 Bean），并通过构造函数（Lombok 的 `@RequiredArgsConstructor` 会把 `private final` 字段自动生成构造函数）把依赖自动塞进来。
2. **动态代理与 `@Transactional` 失效陷阱**：
   * Spring 事务底层靠**动态代理**实现——当你从外部调用 `serviceA.method1()` 时，实际上是先进入 Spring 生成的代理壳子开启数据库连接事务，再执行你的代码，最后提交或回滚。
   * 如果在同一个类里 `this.method2()` 自调用，调用没有经过事务代理，内层注解不会单独生效。外层已经有事务时，这些 SQL 仍可能加入外层事务。外层未开事务时，不能指望内层注解自动开启事务。
   * `approveAndMerge` 将耗时的 Git 操作放在数据库业务事务之外。随后用 `TransactionTemplate` 包裹 Run、Task 和审批记录等写入，明确数据库事务范围。Git 和 MySQL 各自完成操作，中途故障由对账处理。 [审批服务](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java)
   > **📌 示例 1：为什么 `@Transactional` 同类自调用会失效？**
   > ```java
   > // ❌ 错误写法：外部调 approveAndMerge() 时没开事务，内部 this.saveToDb() 绕过了 Spring 代理！
   > public void approveAndMerge() {
   >     gitMerge();            // 外部 I/O
   >     this.saveToDb();       // 外层无事务，自调用不会因内层注解开启事务。
   > }
   > @Transactional
   > public void saveToDb() { ... }
   >
   > // ✅ 本项目正确写法（ApprovalService.java）：外部先做 Git，再用 TransactionTemplate 精确包裹 DB 事务
   > public void approveAndMerge() {
   >     gitMerge();            // 事务外执行，不占用数据库连接池
   >     transactionTemplate.execute(status -> {
   >         runMapper.casUpdateApprovalState(...);   // Run -> SUCCEEDED
   >         taskMapper.updateStatusIfCurrentRun(...);// Task -> SUCCEEDED
   >         approvalLogMapper.insert(...);           // 写审批日志（若这里报错，上面两步一起回滚！）
   >     });
   > }
   > ```
3. **`TransactionSynchronizationManager.afterCommit()`**：
   * **痛点**：事务里刚刚 `INSERT` 了一条任务事件，还没 `COMMIT`，你就急着发 Redis 广播通知前端来查库——前端毫秒级查库时，因为 MySQL 事务隔离（读不到未提交数据），竟然查出旧数据或 404！
   * **解法**：注册一个 `afterCommit()` 回调钩子，等 MySQL 真正提交成功后的那一刻，再把消息发给 Redis。

### 3.2 MySQL 并发基石：隔离级别、锁、CAS、写偏斜与窗口函数
1. **行锁（`SELECT ... FOR UPDATE`，悲观锁）**：
   * 同一条项目行被加锁后，其他事务申请冲突锁时需要等待。普通一致性查询通常仍能读取它可见的版本。锁通常持续到持有它的事务结束。
   * **用途**：本项目在 [ScheduleTaskService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ScheduleTaskService.java) 修改任务依赖前，先对**所属项目行**执行 `SELECT * FROM af_project WHERE id = ? FOR UPDATE`。
2. **乐观锁（`version` 字段）与 CAS（Compare-And-Swap）**：
   * 编辑时用 `WHERE id=10 AND version=3` 检查记录，同时 `SET version = version + 1`。影响 1 行表示这次条件更新成功。影响 0 行表示某个条件不成立，例如版本已变化或记录已不存在。
   * 乐观锁让应用不用在用户填写表单时长期占用数据库锁。真正执行 `UPDATE` 时，数据库仍会获取写入所需的锁，必要时等待，通常在事务结束时释放。
   * **用途**：① 多人编辑同一排期任务防覆盖（返回 HTTP 409 Conflict）；② 多台 Worker 抢占同一个 `READY` 任务的分布式租约（`claimLeaseCas`）。
3. **写偏斜（Write Skew）——大厂 P7 最爱考的 MVCC 深水题！**
   * **场景**：在 MySQL InnoDB 的 **Repeatable Read（可重复读，简称 RR）** 下，普通 `SELECT` 使用事务第一次一致性读建立的快照，后续普通查询通常继续使用这个快照。
   * **并发场景**。图上箭头从前置任务指向下游。事务 1 设置 A 依赖 B，新增边 `B→A`。事务 2 同时设置 B 依赖 A，新增边 `A→B`。各自读到的图都无环。两个事务修改不同的行，单行乐观锁不会产生冲突，两次提交完成后便出现 `A→B→A`。
   * **设计思路**。用同一条项目行的 `SELECT ... FOR UPDATE` 串行化拓扑变更。取得锁之后还要看到前一个事务已提交的依赖图。选择 `READ COMMITTED` 后，新的普通查询会重新获取已提交的视图。
   > **📌 示例 2：并发写偏斜（Write Skew）时间线推演（假设项目 #1 下有任务 A、任务 B，初始互不依赖）**
   >
   > | 时刻 | 事务 1（Alice 设置 `A 依赖 B`） | 事务 2（Bob 设置 `B 依赖 A`） | 无项目行锁的结果 | 加 `af_project FOR UPDATE` 后的结果 |
   > |---|---|---|---|---|
   > | `t1` | 开启事务 | 开启事务 | — | 事务 1 抢到项目 #1 行锁；事务 2 **阻塞排队** |
   > | `t2` | 普通 `SELECT` 快照读，图无环 | 普通 `SELECT` 快照读，看不到 `B→A` | 双方都通过 Kahn 判环 | 事务 1 判定无环，写入 `B→A` 并提交释放锁 |
   > | `t3` | `UPDATE 任务A (version 0→1)` 提交 | `UPDATE 任务B (version 0→1)` 提交 | 修改不同行，乐观锁不冲突，形成 `A↔B` | 事务 2 读到 `B→A` 后再校验 `A→B`，检出成环并返回 HTTP 400 |
   >
   > **真实 MySQL 复测**。旧版先读任务后拿项目锁，在默认 RR 下可沿用旧快照，两次修改均可提交。新版用 `READ_COMMITTED`，先查询所属项目 ID，再拿锁、重新读任务和依赖图。同一组并发用例中，第二次修改读到了第一次提交的依赖，并因成环被拒绝。 [ScheduleTaskService.java](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ScheduleTaskService.java) · [MySQL 并发测试](../agentflow/agentflow-core/src/test/java/cn/agentflow/core/service/ScheduleTaskMySqlConcurrencyTest.java)
4. **MySQL 8+ 窗口函数 `ROW_NUMBER() OVER (PARTITION BY ... ORDER BY ...)`**：
   * 先按 `project_id` 分组，组内按 `id` 编号。外层按 `(组内编号, id)` 取本批候选，相当于先看各项目的第一个候选，再看第二个。它改善了同一批次中的项目分布。项目数大于批次、配额不足或某项目持续排在前面时，仍需单独验证等待时间。
   > **📌 示例 3：6 条 `READY` 任务实操对比（假设单次分片 `LIMIT 3`，项目 A 预算已耗尽）**
   >
   > | `run.id` | `project_id` | 老 SQL (`ORDER BY id ASC LIMIT 3`) | 窗口函数算出组内序号 `rn` | 新 SQL (`ORDER BY rn ASC, id ASC LIMIT 3`) |
   > |---|---|---|---|---|
   > | `101` | 项目 A（预算耗尽） | ✅ 选中（第 1 位） | `rn = 1` | ✅ 选中（第 1 位，随后退避 60s） |
   > | `102` | 项目 A（预算耗尽） | ✅ 选中（第 2 位） | `rn = 2` | — |
   > | `103` | 项目 A（预算耗尽） | ✅ 选中（第 3 位） | `rn = 3` | — |
   > | `104` | 项目 A（预算耗尽） | — | `rn = 4` | — |
   > | `105` | **项目 B（正常）** | ❌ **被饿死！** | `rn = 1` | ✅ **选中（第 2 位，立即执行！）** |
   > | `106` | **项目 C（正常）** | ❌ **被饿死！** | `rn = 1` | ✅ **选中（第 3 位，立即执行！）** |

### 3.3 Redis 四把瑞士军刀：单线程 Lua、ZSET、SET NX 分布式锁、Pub/Sub
1. **为什么 Redis + Lua 脚本是原子的？**
   * Redis 处理命令的核心事件循环是**单线程**的。如果你在 Java 里先 `GET` 再 `if` 判断再 `SET`，中间可能插进别的 Worker 的请求造成竞态；把判断和写入打包成一段 **Lua 脚本** 交给 Redis 执行，Redis 会一口气跑完整个脚本，中间绝不插队，天然原子！
2. **ZSET（有序集合）的妙用**：
   * ZSET 里每个元素都有一个 `member`（唯一名字）和一个 `score`（浮点数分数，通常存毫秒时间戳），支持按分数范围瞬间删除（`ZREMRANGEBYSCORE`）和统计总数（`ZCARD`）。
   * **用途 1（真滑动窗口 RPM 限流）**：`score = 当前毫秒时间戳`，每次请求先把 `score < now - 60000`（1 分钟前）的记录全删掉，若剩下 `ZCARD >= limit` 直接拒绝（绝不插入），否则插入当前时间戳。
   > **📌 示例 4：为什么固定窗口会被“2 倍突发”击穿，而 ZSET 滑动窗口不会？（假设上限 `120 次/分钟`）**
   > * **固定窗口（`INCR key` + `EXPIRE 60`）**：`00:00–00:59` 是一个窗口，`01:00–01:59` 是下一个窗口。攻击者在 **`00:59` 瞬间打入 120 次**（放行），2 秒后 **`01:01` 计数器清零，又瞬间打入 120 次**（放行）→ 实际在 `00:59–01:01` **短短 2 秒内放行了 240 次（超标 2 倍）**！
   > * **本项目 ZSET 滑动窗口**：`00:59` 写入 120 个时间戳（score = `59000`）。到 **`01:01`（`61000`）** 新请求到来时，Lua 先清除 `61000 - 60000 = 1000` 之前的旧数据——`59000` 依然在窗口内！`ZCARD = 120 >= 120`，直接 `return 0` 拒绝且**不写入 ZSET**，严丝合缝！
   * **用途 2（防泄露分布式并发信号量）**：用普通 `INCR/DECR` 计数器当信号量有个致命坑——如果 Worker 突然 `kill -9` 没执行 `DECR`，槽位就**永久泄露**了！换成 ZSET 后，`member = run:10:t1`、`score = 过期时间戳`，每次抢槽位先 `ZREMRANGEBYSCORE` 清理过期僵尸成员，就算节点直接拔电源，到期也能自动释放，绝不永久死锁！
3. **分布式锁的三个进化段位**：
   * 段位 1：`SET key value NX PX 30000`（原子加锁+防死锁 TTL）；
   * 段位 2：解锁必须用 **Lua 脚本比对 `value`（随机 UUID）再 `DEL`**，防止 A 锁超时释放后误删了 B 刚加的锁；
   * 段位 3（**Watchdog 看门狗续期**，类 Redisson）：如果业务逻辑（如大仓库 `git merge`）跑了 45 秒超过了 30 秒 TTL 怎么办？开一个后台守护线程，每 `TTL / 3`（10 秒）执行 Lua `Compare-and-PEXPIRE` 自动给锁续命，业务执行完 `finally` 取消看门狗并安全解锁！我们已经在 [RedisDistributedLock.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisDistributedLock.java) 完整实现了这三个段位！
4. **Redis Pub/Sub（发布/订阅）的本质**：
   * **大白话**：像**校园大广播**，喊一嗓子，此刻在线听着的人立刻收到（毫秒级延迟）；但**不存盘**，喊的时候谁掉线了就听不见了。
   * **大厂面试红线**：绝不能把 Pub/Sub 当成可靠消息队列（RocketMQ/Kafka）来吹！必须搭配 **DB 事实来源 + 兜底机制**（我们：SSE 靠 MySQL `af_agent_event` + `Last-Event-ID` 补发；跨进程强杀靠 DB `CANCELLED` + 2s Watchdog 轮询兜底；事件唤醒靠 30s 兜底巡检）。

### 3.4 分布式一致性的灵魂：租约（Lease）与 Fencing Token（围栏令牌）
> **这是整个项目含金量最高、大厂 P7/P8 最必问的知识点！用“酒店换房卡”1 分钟秒懂：**
* **问题（假死脑裂）**：Worker A 抢到了任务 #10 的执行权（租约 60 秒）。跑了一半，Worker A 遭遇 Java Full GC 停顿（或者宿主机网络断了）70 秒。控制面发现 A 超过 60 秒没发心跳，以为 A 死了，就把任务 #10 回收派给 Worker B 跑。结果此时 Worker A 突然“诈尸”醒来，把旧结果覆盖写进了数据库，甚至把 B 的最新成果给冲掉了！
* **解法（Fencing Token 围栏令牌）**：
  * 想象酒店前台发房卡：客人 A 入住拿到**第 1 代房卡（`lease_token = 1`）**；退房超时后前台给新客人 B 发了**第 2 代房卡（`lease_token = 2`）**，同时门锁自动把最低准入版本号升级为 `2`！
  * 哪怕客人 A 没交旧房卡、半夜跑回来刷 `token = 1`，**门锁（MySQL 的 `WHERE lease_token = #{leaseToken}`）会直接亮红灯拒之门外**！
* **更深一层（我们在 P0 加固中解决的终极追问）**：
  * 客人 A 如果发现网络断了联系不上前台，不能闷头干活到天亮，必须看自己手上的**本地倒计时表（`System.nanoTime()`）**，超过租约期限主动停止干活（自杀）；
  * 酒店保洁（控制面回收器）进房间清垃圾前，必须先去前台 CAS 登记退房成功，且只清理“第 1 代房卡”留下的物品，绝不能误杀刚入住的第 2 代客人 B 的东西！

### 3.5 Git Worktree vs Git Clone vs Git Branch
* **普通 `git checkout` 为什么不行？** 同一个本地仓库目录同一时刻只能 `checkout` 一个分支。如果 Worker 1 切到分支 A 写代码，Worker 2 切到分支 B，工作区文件直接撞得稀碎！
* **`git clone` 为什么太重？** 每个任务克隆一份 1GB 的大仓库，磁盘和网络直接爆炸。
* `git worktree add` 让同一仓库有多个工作目录。各目录正常检出不同任务分支，并共享历史对象。工作文件和构建产物仍会占磁盘。操作共享仓库时，项目用仓库锁协调创建工作区与主分支合并。两个 Run 修改同一个接口契约时，仍可能发生业务冲突。

### 3.6 图论与拓扑排序：Kahn 算法检测 DAG 环
* **DAG（有向无环图）**：任务 B 依赖任务 A，画一条有向边 `A → B`（含义：A 必须先审批合并完成，B 才能启动）。如果出现 `A → B → C → A`，谁都等谁，永远启动不了（死锁）。
* **Kahn 算法怎么 10 行代码判环？**
  1. 统计每个节点的**入度**（有多少个前置任务指向它）；
  2. 把所有**入度为 0**（没有任何前置依赖）的节点放进队列；
  3. 不断出队一个节点 `cur`（计数 `visited++`），把它指向的下游节点入度减 1；若某个下游入度减到 0，也入队；
  4. 队列空后，如果 **`visited < 总节点数`**，说明剩下的节点互相指着对方入度永远降不到 0——**一定存在环！直接拦截返回 HTTP 400！**
  * 时间复杂度：`O(V + E)`（V 是任务数，E 是依赖边数）。
  > **📌 示例 5：手算追踪 Kahn 算法判环**
  > * **情况 1（合法 DAG：`A → B → C`）**：初始入度 `A:0, B:1, C:1` → `A` 入队 → 出队 `A`（`visited=1`，`B` 入度减为 `0` 入队）→ 出队 `B`（`visited=2`，`C` 入度减为 `0` 入队）→ 出队 `C`（`visited=3`）→ 队列空，`visited(3) == 总节点数(3)` → **✅ 无环通过！**
  > * **情况 2（非法成环：`A → B → C → A`）**：初始入度 `A:1, B:1, C:1` → **没有任何入度为 0 的节点能入队！** 队列直接为空，`visited(0) < 总节点数(3)` → **❌ 检测到循环依赖，拦截返回 HTTP 400！**

### 3.7 SSE（Server-Sent Events）vs WebSocket vs 轮询
* **轮询**：前端每秒发 HTTP 请求问“有新日志吗”，空请求浪费服务器资源、延迟高。
* **WebSocket**：全双工长连接（客户端和服务端双向高频发消息），适合聊天室/网游，但协议升级、断线重连和网关透传成本较高。
* **SSE（本项目选型）**：基于标准 HTTP/1.1 的**服务端单向推流**（`Content-Type: text/event-stream`），天生契合 AI 打字机流式日志推送！浏览器原生 `EventSource` 断线会自动重连，并自动携带 **`Last-Event-ID`** 请求头告诉服务端“我断线前收到第 105 条了，请把 105 之后漏掉的补给我”！

### 3.8 JWT 与 RBAC 基础
* **JWT（JSON Web Token）**：由 `Header.Payload.Signature` 三段 Base64 拼成。登录成功后服务端用密钥做 **HMAC-SHA256 签名**发给前端；之后前端每次请求带 `Authorization: Bearer <token>`，拦截器验签通过后解析出 `memberId/role` 放进 **`ThreadLocal`（`AuthContext`）**，请求结束在 `afterCompletion` 中务必 **`AuthContext.clear()`** 防止 Tomcat 线程池复用引发内存泄漏与串号（大厂经典高频坑！）。
* **RBAC（基于角色的访问控制）**。当前 API 只允许 `ADMIN` 批准合并。打回接口读取已登录用户身份，允许普通成员提交打回意见。 [RunController.java](../agentflow/agentflow-server/src/main/java/cn/agentflow/server/controller/RunController.java)

---

## 四、项目背景与架构演进史

### 4.1 痛点背景：为什么单机 AI 工具满足不了团队协作？
个人在终端里敲 `claude` 或用 Cursor 写代码时非常爽，但放到 3~10 人实验室或研发小组中，立刻暴露 **5 大工程痛点**：
1. **无法预约错峰与周期执行**：没人想半夜 2 点守在电脑前敲命令；每周五定期跑回归+出周报需要自动滚动排期。
2. **多人共享仓库并发冲突**：3 个人同时让 AI 改同一个仓库，没有分支隔离就会互相覆盖文件。
3. **跨任务依赖缺乏门禁**：任务 #2（跑实验脚本）依赖任务 #1（实现核心算法）合并主干后才能跑，人工盯着接力效率极低。
4. **AI 执行是“失控黑盒”**：AI 陷入改报错循环、或者静默子进程卡死，一觉醒来 API 额度全烧光。
5. **缺乏人工代码审查（HITL）**：绝不能让 AI 直接 `git push main`，必须产出可视化 Diff 由负责人审批合并，不满意还能带着上下文打回原分支续改。

**先选一个能验收的业务场景**。例如，小型研发团队在周五安排 Agent 给登录接口补测试。管理员审阅 Diff 并合入以后，更新接口说明的任务才可以运行。排期解决何时使用共享执行资源，DAG 解决前面的成果何时可以被后面使用，审批解决谁能把变更合入主干。单人处理一条短任务时，CLI 加人工审查就能完成这件事。

| 要验证的问题 | 如何观察 |
|---|---|
| 排期是否帮助分配资源 | 记录任务预约时间、实际开始时间、排队原因及执行上限。`scheduled_at` 是最早可自动派发时间，`end_at` 目前用于日历展示。 |
| 依赖是否真的挡住错误启动 | 让任务 B 依赖 A。A 进入 `WAITING_APPROVAL` 时 B 应继续等待，A 合入后 B 才能被激活。 |
| 审批是否缩短交付时间 | 把进入待审、审查耗时、打回次数、合入时间和产物验收分开记录。只统计待审数量，无法判断人工队列是否成了瓶颈。 |
| 适用场景是否有实际证据 | 先用代码和 Git 可审查的文档讲项目。实验分析和例行巡检可以作为目标用例，是否已经验证取决于实际输入、产物和验收记录。 |

### 4.2 整体架构：控制面与执行面分离

```mermaid
flowchart TB
    subgraph Client["前端协作层 (React + TypeScript)"]
        UI["课程表周排期看板 / 集群监控大盘 / Diff审批抽屉"]
    end

    subgraph ControlPlane["控制面 (agentflow-server :8080 + control-worker :8082)"]
        API["REST API + JWT/RBAC 拦截器"]
        SSE["SseBrokerService (分页Last-Event-ID + 水位去重)"]
        Bridge["调度事件桥 (250ms 合并唤醒)"]
        Sup["调度器 (作业触发和投递)"]
        CtrlW["control-worker (10s巡检: 到点激活/CAS租约回收/MERGING对账)"]
    end

    subgraph DataInfra["数据与协调底座"]
        MySQL[("MySQL\n业务库 + 调度库")]
        Redis[("Redis 8\n注册中心 / 滑动窗口 / 代际槽位 / 看门狗锁 / PubSub")]
    end

    subgraph ExecPlane["执行面 (Worker 进程，示例端口 8081 / 8083)"]
        W1["coding-worker #1\nOrchestrator + GitWorktree + Watchdog"]
        W2["coding-worker #2\nOrchestrator + GitWorktree + Watchdog"]
        SB["执行引擎：Docker / 本地 CLI / Mock 三选一"]
    end
    Model["模型 API（真实执行）"]

    UI -->|HTTPS REST / JWT| API
    SSE -->|SSE 实时流| UI
    API --> MySQL
    API -->|afterCommit事件 / 唤醒 / 强杀| Redis
    Redis -->|dispatch信号| Bridge
    Bridge -->|manualTriggerJob| Sup
    Sup <-->|注册发现| Redis
    Sup -->|触发控制巡检| CtrlW
    Sup -->|动态分片路由| W1
    Sup -->|动态分片路由| W2
    CtrlW --> MySQL
    CtrlW --> Redis
    W1 --> MySQL
    W1 --> Redis
    W1 --> SB
    W2 --> MySQL
    W2 --> Redis
    W2 --> SB
    SB -->|仅 Docker 与本地 CLI 路径| Model
    Redis -->|SSE事件频道| SSE
```

### 4.3 项目真实演进史（面试讲“迭代思考”的绝佳素材！）
* **v1.0（骨架跑通）**。接入 Worker 分组和任务投递，搭建 7 张业务表、基础 CAS 租约、Git Worktree、执行引擎、Diff 审批与前端周视图。
* **v1.1（工程治理升级）**：
  * 把高频 3 秒轮询改为 **250ms 事件驱动防抖 + 30s 兜底**；
  * 上线 **JWT + RBAC**、**CRON 周期自滚动**、**毒丸任务 3 次退避死信**、**Redis Pub/Sub 跨进程强杀**、**`afterCommit` SSE 防脏读**、**流式 Turn 级预算熔断 & 工具死循环防护**；
  * 实机跑真实 DeepSeek 并发时抓出两个真实 Bug：**流式多内容块重复计费误熔断**（修复为 `message.id` 去重 + 缓存 0.1x 折算）、**槽位释放后 18s 延迟补位**（修复为 `finally` 即时唤醒降至 1s）。
* **v1.2（100 任务混沌压测 + P0 级分布式正确性全面加固）**：
  * 100 任务脉冲 + `kill -9` 混沌压测第 1 轮抓出两个高并发深水 Bug：**排队态误消耗 RPM 令牌桶** 与 **Git 锁 `waitTimeout < leaseTime` 倒挂**，修复后压测成功率从 94% 提升至 **100/100**；
  * 对照审查清单增加跨项目分片、租约代际校验、孤儿资源回收、Redis 滑动窗口、DAG 项目行锁、`MERGING` 对账、进程看门狗、部分用量结算和 SSE 分页回放。随后补充真实 MySQL 并发测试，纠正了项目行锁与旧事务快照仍可能并存的问题。

---

## 五、项目全流程深度拆解

面试官最常让你画的一张图就是：**“请从头到尾讲一遍，用户在网页上点一个排期任务，到最后代码合并进主分支，中间每一步经历了哪些组件？”**  
下面这 3 张图，建议你合上文档自己在白纸上画两遍！

### 5.1 完整端到端业务时序图（正常主链路）

**动手例 9 · 在同一个仓库给登录接口补测试**

假设 `Task 101` 要给登录接口补测试，`Task 102` 要根据测试结果更新说明文档。两项任务都已到期，102 依赖 101。以下 ID 都是便于跟读的假设值。

| 发生什么 | Task 的变化 | Run 的变化 |
|---|---|---|
| 巡检发现两项任务到期 | 101 进入 `QUEUED`，102 进入 `PENDING_DEPS` | 为 101 创建 `Run 501`，状态为 `READY` |
| Worker 领取任务并生成测试 | 101 从 `RUNNING` 进入 `WAITING_APPROVAL` | 501 从 `RUNNING` 进入 `WAITING_APPROVAL`，保存 Diff |
| 审批人要求补一个空密码用例 | 101 回到 `QUEUED`，`current_run_id` 指向 502 | 501 标记 `CHANGES_REQUESTED`，新建 `Run 502` 携带原分支和评审意见 |
| 修订后批准并合并 | 101 进入 `SUCCEEDED`，102 满足依赖后进入 `QUEUED` | 502 经 `MERGING` 进入 `SUCCEEDED`，为 102 创建新的 `READY` Run |

**停一下想想**。501 已经产生 Diff 时，102 为什么还要等？依赖判断看任务 101 是否完成审批并合入主干。`session_id` 可随打回请求传给新 Run，CLI 是否能恢复对话还取决于会话文件是否可用。

```mermaid
sequenceDiagram
    autonumber
    actor User as 团队成员 / 组长
    participant Web as React 课程表前端
    participant Server as agentflow-server (8080)
    participant MySQL as MySQL (业务库 / 调度库)
    participant Redis as Redis 8
    participant Ctrl as control-worker (8082)
    participant CodeW as coding-worker (8081/8083)
    participant Agent as 执行引擎（按模式）

    User->>Web: 1. 登录并点击课程表空白格创建排期任务
    Web->>Server: POST /api/v1/projects/{pid}/tasks (Bearer JWT)
    Server->>MySQL: lockByIdForUpdate(project) + Kahn判环 + INSERT af_schedule_task(SCHEDULED)
    Server-->>Redis: afterCommit 广播 TASK_UPDATED
    Redis-->>Server: SseBrokerService 推送所有在线成员刷新日历

    Note over Ctrl,MySQL: 到达 scheduled_at（或用户点“立即启动”）
    Ctrl->>MySQL: 巡检到期任务 + 检查前置依赖是否满足 -> INSERT IGNORE af_run(READY)
    Ctrl->>Redis: 发布 dispatch 唤醒信号 (agentflow:control:dispatch)
    Redis->>Server: 调度事件桥合并 250ms 窗口内的唤醒信号
    Server->>MySQL: 触发派发作业并生成调度实例
    Server->>CodeW: split() 窗口函数公平捞取 READY Run，动态分片路由至各 coding-worker

    CodeW->>MySQL: 检查项目日预算（超限则 deferReadyRun 60s）
    CodeW->>Redis: Lua 抢占代际并发槽位 (run:id:tN) + 真 ZSET 滑动窗口 RPM
    CodeW->>MySQL: claimLeaseCas (expectedVersion + expectedLeaseToken) 原子抢占 RUNNING
    Note over CodeW: 启动心跳线程(续租DB + 续期Redis槽位 + 本地单调时钟自杀保护)
    CodeW->>Redis: 获取看门狗分布式仓库锁 (agentflow:lock:git:xxx)
    CodeW->>CodeW: git worktree add 创建独立分支工作区
    CodeW->>Agent: 启动容器/CLI + 挂载静默超时 Watchdog

    loop 流式逐行解析 stream-json
        Agent-->>CodeW: thinking / tool_use / tool_result / usage
        CodeW->>MySQL: 落库 af_agent_event
        CodeW->>Redis: 发布 SSE 事件 -> 实时推流至前端抽屉
        Note over CodeW: 实时检查: message.id去重 + 0.1x缓存等效Token预算 + 工具死循环上限
    end

    Agent-->>CodeW: 产出代码/文档与单元测试并退出
    CodeW->>CodeW: git add & commit + 提取 git diff
    CodeW->>MySQL: completeWithFence (带 lease_token + lease_until>=NOW) -> WAITING_APPROVAL
    CodeW->>Redis: finally 释放本代际槽位 + 若有排队 READY 立即发唤醒信号 (1s 补位)

    User->>Web: 组长(ADMIN)打开抽屉审查 Git Diff，点击“批准合并”
    Web->>Server: POST /api/v1/runs/{runId}/approve (RBAC 校验 ADMIN)
    Server->>MySQL: CAS 状态 WAITING_APPROVAL -> MERGING
    Server->>Redis: 获取看门狗分布式仓库锁
    Server->>Server: git merge --no-ff (冲突则自动 git merge --abort 回滚)
    Server->>MySQL: TransactionTemplate 原子落库: Run/Task->SUCCEEDED + 审批日志 + CRON重排
    Server->>MySQL: 立即检查并激活被解锁的下游 DAG 任务
```

### 5.2 两层状态机全景（Task 状态机 vs Run 状态机）

> **核心原则**：**`af_run` 是单次执行的权威事实来源**，`af_schedule_task` 是聚合视图（通过 `current_run_id` 指向最新一次 Run；一个 Task 可以因为打回续改或周期执行对应多个 Run！）。

#### A. 排期任务状态机（`af_schedule_task.status`）
```mermaid
stateDiagram-v2
    [*] --> SCHEDULED: 创建排期任务
    SCHEDULED --> PENDING_DEPS: 到点但仍有前置依赖未满足
    PENDING_DEPS --> QUEUED: 前置任务审批合并解锁
    SCHEDULED --> QUEUED: 到点且无未完成前置 / 手动触发
    QUEUED --> RUNNING: coding-worker CAS抢占租约
    RUNNING --> WAITING_APPROVAL: 执行成功产出Diff
    RUNNING --> FAILED: 超预算/死循环/毒丸死信/异常
    RUNNING --> CANCELLED: 成员主动取消
    WAITING_APPROVAL --> SUCCEEDED: ADMIN审批合并(ONCE任务)
    WAITING_APPROVAL --> SCHEDULED: ADMIN审批合并(CRON自动滚入下周期)
    WAITING_APPROVAL --> QUEUED: 成员打回意见(生成新Run)
```

#### B. 执行实例状态机（`af_run.status`）
```mermaid
stateDiagram-v2
    [*] --> READY: Control激活 / 手动触发 / 打回新建
    READY --> RUNNING: claimLeaseCas (version + lease_token+1 + attempt+1)
    RUNNING --> READY: Worker失联租约过期 -> 先CAS回收再清理(attempt < 3)
    RUNNING --> FAILED: 租约过期达毒丸上限(attempt >= 3) / 熔断 / 报错
    RUNNING --> CANCELLED: 成员取消(跨进程强杀)
    RUNNING --> WAITING_APPROVAL: completeWithFence 写Diff就绪
    WAITING_APPROVAL --> MERGING: ADMIN点审批 CAS抢合并权
    MERGING --> WAITING_APPROVAL: Git合并冲突回滚 / 崩溃对账发现未合入
    MERGING --> SUCCEEDED: Git合并成功 + 事务落库 / 崩溃对账发现已合入
    WAITING_APPROVAL --> CHANGES_REQUESTED: 成员打回(并创建新READY Run)
```

### 5.3 五大异常分支的完整自愈流转（面试官最爱挑异常问！）
1. **Worker 突然断电 / `kill -9` 崩溃**：
   * 心跳中断 → `af_run.lease_until` 过期 → `control-worker` 每 10 秒巡检扫出过期记录 → **先执行 CAS 回收**（若 `attempt_no < 3` 改回 `READY` 并设指数退避 `next_retry_at`；若 `attempt_no >= 3` 转入死信 `FAILED` 防止毒丸拖垮集群）→ **仅当 CAS 成功（返回 1）才按旧 `lease_token` 清理孤儿容器并释放旧代际 Redis 槽位** → 存活 Worker 重新抢占继续跑。
2. **Worker 遭遇 Full GC 假死 / DB 断网**：
   * 心跳线程发现 `renewLease` 返回 0，或抛出 DB 异常且距上次成功续租已逼近本地单调时钟安全期限 → 主动 `leaseLost=true` 并强杀子进程，放弃所有回写；即使极端情况下冲去写库，也会被 SQL 的 `WHERE lease_token = #{leaseToken} AND lease_until >= NOW()` 彻底拦截。
3. **AI 死循环或狂烧 Token / 子进程静默卡死**：
   * 协议解析器按 `message.id` 去重累加等效预算（缓存 `0.1x`），超限或工具调用 > 40 次或连续报错 ≥ 5 次立即强杀进程，并用流式累计 Token 以 `run-<id>-att-<att>-partial` 幂等补记账本；
   * 若子进程既不报错也不吐一行日志导致 `readLine()` 阻塞，独立 **Watchdog 线程**到超时点（或每 2s 轮询发现 DB 已取消）直接强杀进程树。
4. **成员点击“取消运行”**：
   * 先执行 `runMapper.cancelRun(runId)`（仅允许取消 `READY/RUNNING/WAITING_APPROVAL`，若返回 0 说明已终态直接抛错拒改 Task）→ 校验通过后按 `current_run_id` 更新 Task 为 `CANCELLED` → 广播 Redis Pub/Sub `KILL` 信号（毫秒级到达远端 Worker 强杀进程树）→ 兜底路径由 Worker 的 2s Watchdog 轮询 DB 发现 `CANCELLED` 强杀。
5. **审批合并写库前 Server 宕机**：
   * Run 卡在 `MERGING` 超过 90 秒后，巡检用 `git merge-base --is-ancestor <branch> <base>` 检查提交祖先关系。已合入时，在业务事务中补写 Run、Task 和审批日志。当前周期 Run 还会滚动下一次排期。未合入时，尝试回到 `WAITING_APPROVAL` 以便重新审批。

### 5.4 业务核查与修复

| 从用户操作提出的问题 | 核实与处理 |
|---|---|
| **编辑以后还能执行吗？** 只把开始时间改到结束时间之后，或切换到周期但忘填 Cron，会发生什么？ | 旧版只在创建时检查完整配置。编辑现在先合并已有值和本次修改，再校验时间、周期类型和表达式，非法配置返回 400。 |
| **删除会留下什么？** A 是 B 的前置，或者 A 已经执行过，此时删除 A 会怎样？ | 旧版会直接删 Task，造成下游等待一个不存在的前置，或执行/审批记录找不到所属排期。现在返回 409，未被其他排期引用且无 Run 记录的任务才可删除。 |
| **两个人分别编辑 A 和 B，为什么还有可能成环？** | 在独立 MySQL 的默认 RR 环境重放两个事务，证实旧代码在拿到项目锁后仍可以读取旧图。改为 `READ_COMMITTED` 并在项目锁后重新读取，复测第二次修改被拒。 |
| **为什么一批等审批的任务能拖住无关项目？** | 旧版只看最早一页，长期 `PENDING_DEPS` 的任务占满该页。现在以 `(scheduled_at, id)` 为游标向后翻页，只有成功入队才计入本轮激活配额。 |
| **巡检已读到待执行任务，这时有人删除或手动启动怎么办？** | 旧版会沿用扫描时的排期。现在自动激活先拿与手动启动、删除共用的项目锁，再核对任务依然存在、已经到期、依赖满足且没有活跃 Run。Run 的插入与 Task 入队在同一业务事务内完成。 |
| **周期任务合并后写库失败，恢复完成为什么没有下一期？** | 旧版恢复只把状态补为成功，漏掉正常审批的重排。现在两条路径共用下一次执行时间的计算与写入，只有 Run 仍是 Task 的当前执行才会改排期。 |
| **周期任务已审批合入，为什么下游还显示等待？** | 审批结束时，周期 Task 已排入下一期，状态回到 `SCHEDULED`。现在依赖检查同时读取当前 Run 的审批结果和下一期时间。只要当前 Run 已成功且下一期还没到点，下游就能满足这条依赖。 |

**动手例 14 · A 未审批，但 C 可以执行**。假设每页查 2 条，任务 B1、B2、B3 都在等待 A 审批，独立任务 C 排在第 4 条。旧扫描每轮只看前两条。新扫描会继续查询下一页，把 B1、B2、B3 留在 `PENDING_DEPS`，让 C 进入 `QUEUED`。等待任务多时，巡检仍可能需要扫描多页，分页只限制单页大小和成功激活数。

**动手例 15 · 周期任务换了排期，审批结果还在。** A 每天 09:00 执行。周一 09:12 审批合入后，A 的 Task 已排到周二 09:00，但仍关联周一审批成功的 Run。周一 09:15 到期的 B 可以使用这次结果。到了周二 09:00，即使巡检还没生成新 Run，旧结果也不能再放行 B。两条前置依赖都满足时才会入队。自动巡检在项目锁内复查，手动启动用同一条规则。 [依赖查询](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfScheduleTaskMapper.java) · [巡检服务](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java)

依赖仍指向 Task ID。多个周期前置需要在启动时同时满足各自的有效期。如果各自的有效期长期错开，下游会继续等待。若业务要求周报必须消费指定周次的结果，需要单独记录下游该期与前置 Run 的对应关系。

---

## 六、项目中的各个部分核心知识点精讲（8 大核心模块）

这一章把项目中每一个模块背后对应的**大厂高频考点**彻底掰开揉碎讲透。每个模块按 **「为什么需要 → 容易踩什么坑 → 我们怎么落地 → 面试延伸」** 组织。

---

### 模块 1：双数据源与 Worker 分组
* **为什么需要双数据源隔离？**
  * `agentflow-server` 内的调度器访问调度库，业务 API 访问业务库。两套 `DataSource` 提供独立连接配置，需要显式指定业务 Mapper 和事务管理器使用的连接。两个库可以位于同一 MySQL 实例，实例故障时两边都会受影响。
* **我们的落地方式**（[AgentFlowCoreConfig.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/config/AgentFlowCoreConfig.java)）：
  * 用 `@MapperScan(basePackages = "cn.agentflow.core.mapper", sqlSessionFactoryRef = "agentFlowSqlSessionFactory")` 把业务 Mapper 绑定到业务库的会话工厂。`agentFlowTransactionManager` 和 `agentFlowTransactionTemplate` 管理这套业务库连接的事务。
* **为什么做异构分组（`agentflow-control` vs `agentflow-coding`）？**
  * 控制面巡检（10s 一次扫到期/过期租约/`MERGING`）是**短平快轻量任务**，要求高响应、不被饿死；AI 执行任务动辄跑几分钟、吃满 CPU/磁盘/网络，是**重负载长任务**。拆成两个独立 Worker 组（甚至生产拆到不同物理机/K8s NodePool），实现线程池与故障域隔离。
* **为什么用“250ms 事件驱动防抖 + 30s 低频兜底”？**
  * 若纯靠 Cron 每 3 秒扫一次库，空闲时每天 28,800 次无效 DB 查询，触发延迟却还要 0~3 秒；若每次创建/完成任务都直接调 `manualTriggerJob`，100 任务脉冲瞬间会轰出 100 次调度风暴。
  * 调度事件桥使用 `AtomicBoolean pending`。对同一个 Server，在一次 250ms 合并窗口里收到多条信号，可以合并成一次派发触发。跨窗口、多实例、满配额及 Worker 排队场景另算，30 秒兜底也不等于 30 秒内一定开始执行。

---

### 模块 2：CAS 分布式租约 + Fencing Token + 心跳续租与本地单调时钟失效隔离（防脑裂终极课）
> **大厂 P7/P8 最爱连续追问 4 层！下面 4 道防线 + 时间线演练背下来，直接封神：**

1. **防线 1：防双抢 + 确定性 Fencing Token 绑定（解决 Q19）**
   * **老坑**：先 `UPDATE ... WHERE status='READY' AND version=?` 再 `SELECT lease_token FROM af_run WHERE id=?`。如果 Worker A 抢占成功后卡顿 65s，期间被回收且 Worker B 抢占（token 变成 2），A 醒来查库居然拿到 B 的 `token=2`！
   * **根治**：`claimLeaseCas` 的 `WHERE` 同时校验 `version = #{expectedVersion} AND lease_token = #{expectedLeaseToken}`，成功即确定拥有 `newToken = expectedLeaseToken + 1`，**完全不用二次查库**！
2. **防线 2：SQL 租约有效期硬校验（解决 Q20）**
   * **老坑**：租约已过期（`lease_until < NOW()`）但控制面还没来得及扫到，旧 Worker 还能继续续租或写终态。
   * **根治**：`renewLease`、`updateRuntimeContext`、`updateSessionIdWithFence`、`completeWithFence` 全部加上 **`AND status = 'RUNNING' AND lease_token = #{leaseToken} AND lease_until >= NOW()`**，且全部采用 MySQL 服务端时间 `NOW()`，不受 Worker 机器时钟偏差影响。
3. **防线 3：心跳异常本地单调时钟失效隔离（解决 Q21）**
   * **老坑**：心跳连 DB 抛超时异常只打日志不自停——如果发生网络分区，旧 Worker 会在不知情的情况下一直跑完浪费算力甚至污染工作区。
   * **根治**：使用**单调时钟 `System.nanoTime()`**（不受 NTP 系统校时回拨影响！）记录 `lastRenewSuccessNanos`。一旦异常持续导致距上次成功续租超过 `leaseDuration - safetyMargin`，心跳线程主动触发 `leaseLost=true` 并调用 `executionEngine.stopRun(runId)` 终止本地沙箱！
4. **防线 4：认识 Fencing 的边界（解决 Q22）**
   * 诚实告知面试官：Fencing Token 保护的是**接受并校验 token 的存储（MySQL、Redis 信号量、Docker 容器标签）**；已经发给外部大模型 API 的 HTTP 请求属于不可撤销副作用（At-Least-Once），所以搭配确定性幂等账本与独立分支人工审批门禁兜底。

> **📌 示例 6：Worker A 发生 Full GC 停顿 70 秒，4 道防线如何联手拦住脑裂？（假设租约 `60s`，任务 `runId=10`）**
>
> | 时刻 | 发生的事件 | MySQL `af_run` 状态 | Redis ZSET 信号量成员 | 最终保护效果 |
> |---|---|---|---|---|
> | `00:00` | Worker A 抢占成功 | `RUNNING`, `token=1`, `lease_until=01:00` | `run:10:t1` | A 启动沙箱正常执行 |
> | `00:25` | Worker A 发生 **Full GC STW 停顿 70 秒**（心跳冻结） | `RUNNING`, `token=1`, `lease_until=01:00` | `run:10:t1` | A 无法发心跳 |
> | `01:05` | `control-worker` 巡检发现 `01:00 < NOW()` | 先 CAS 改为 `READY`（`token=1`, 退避 2s） | CAS 赢后清理 `run:10:t1` + 仅杀 `t1` 孤儿容器 | 正常回收，零误杀 |
> | `01:08` | **Worker B 抢占接管** | `RUNNING`, **`token=2`**, `lease_until=02:08` | **`run:10:t2`** | B 启动新沙箱接力执行 |
> | `01:35` | **Worker A 突然醒来**，试图调 `completeWithFence(runId=10, token=1)` | `WHERE token=1 AND lease_until>=NOW()` → **影响行数 = 0！** | A 进 `finally` 执行 `ZREM run:10:t1` | **A 的旧结果被拒写，且绝不会误删 B 的 `run:10:t2` 槽位！** |

---

### 模块 3：租约抢占回收、孤儿容器 GC、指数退避死信隔离与异步对账补偿
1. **为什么回收器必须“先 CAS，后清理”（解决 Q23 & Q24）？**
   * **致命反例**：如果控制面扫到一条 `lease_until < NOW()` 的快照，先去 `docker rm -f` 杀容器、删 Redis 槽位，最后才执行 DB CAS——万一 Worker 恰好在 1 毫秒前续租成功，或者两个控制面同时扫到且新 attempt 已经启动，先清理就会**把正常运行的任务直接干掉**！
   * **正确顺序**：[ReconciliationService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java) 先执行 `reclaimExpiredLeaseWithBackoff(runId, expiredToken, backoff)`（带 `WHERE lease_token = #{expiredToken} AND lease_until < NOW()`），**只有返回 `1` 的唯一胜出者**才能清理资源；并且清理容器时加双标签 `--filter label=agentflow.run_id=X --filter label=agentflow.lease_token=旧Token`，释放 Redis 槽位也只删 `run:X:t旧Token`！
2. **什么是“毒丸任务（Poison Pill）”？怎么防集群雪崩？**
   * **现象**：如果某个恶意 Prompt 每次运行都会把沙箱 OOM 炸死或触发宿主机异常，系统无限立即重试会把所有 Worker 全部拖垮。
   * **解法**：给 `af_run` 设置 `max_attempts = 3` 与 `next_retry_at`。第 1 次失败快速退避 2s 保障节点宕机快速自愈，后续按 `base * 3^(attempt-1)` 指数退避，达到 3 次直接转入死信 `FAILED` 并推送告警，保护集群稳定。
3. **审批合并的 `MERGING` 崩溃对账（解决 Q33）**：
   * Git 仓库与 MySQL 是两个独立系统，无法做 XA 强原子事务。
   * **解法**：借鉴支付系统对账思想——合并前先把 Run 状态 CAS 改为中间态 `MERGING`；如果 `git merge` 执行完后 Server 崩溃没写 `SUCCEEDED`，控制面巡检扫出超 90s 的 `MERGING` 记录，调用 `git merge-base --is-ancestor <branch> <base>` 查 Git 真相：已合并就补全 `SUCCEEDED` + 审计日志，未合并就退回 `WAITING_APPROVAL`！

**动手例 10 · Git 合进去了，日历却还显示「合并中」**

继续用 `Run 502`。审批时 `main` 指向 `B`，任务分支指向 `C`。假设这两个分支在审批期间没有其他提交。审批服务先将 Run 写为 `MERGING`，接着执行 Git。下面两种故障都可能留下同一个数据库状态。

| 进程在哪一步退出 | 重启时能查到的 Git 状态 | 巡检如何处理 |
|---|---|---|
| Git 已生成合并提交 `M`，尚未写回结果 | `C` 是 `main` 当前提交 `M` 的祖先 | 满足巡检时间条件后，尝试补齐成功状态和审批日志 |
| Git 操作尚未发生 | `main` 仍指向 `B`，`C` 不在其历史中 | 尝试把 Run 退回 `WAITING_APPROVAL`，重新开放审批 |

**停一下想想**。如果对账时 `main` 已从 `M` 前进到 `D`，祖先检查仍可能通过，但当前实现记录的是查询时的主分支头，可能记下 `D`。要定位当时的审批，还需区分审批源提交、原始合并提交和当前主分支头。若本次执行属于每日 02:00 的周期任务，则在恢复成功并且它仍是当前 Run 时，从恢复时间计算下一次 02:00。若恢复时 `current_run_id` 已指向下一条 Run，恢复旧执行的日志不会改写新排期。 [ReconciliationService.java](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java)

---

### 模块 4：Redis + Lua 高并发治理三件套
1. **真 ZSET 滑动窗口 RPM 限流（解决 Q48）**
   * **为什么不用固定窗口 `INCR + EXPIRE`？** ① 固定窗口在 00:59 和 01:00 交界处可瞬间放行 **2 倍** 流量（临界突发）；② 每次 `INCR` 后超限拒绝，被拒绝的请求白白把计数器越加越高。
   * **我们的 Lua 实现**：[RedisRateLimiter.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisRateLimiter.java) 用 `ZREMRANGEBYSCORE` 清除 `[0, now - 60000]` 窗口外数据 → 判断 `ZCARD >= limit` 直接 `return 0`（不插入！）→ 未超限才 `ZADD key now uniqueMember` + `PEXPIRE`。
2. **带代际所有权且自动续期的并发槽位信号量（解决 Q25 & Q26）**
   * **槽位防泄露**：每个活跃 Run 存为 ZSET 成员 `run:<runId>:t<leaseToken>`，`score = now + ttlMs`。抢占前先清除过期分数的僵尸成员。
   * **防误释放**：因为成员带了 `leaseToken`，旧 attempt 诈尸进入 `finally` 执行 `ZREM run:10:t1` 时，绝不会误删新 attempt 的 `run:10:t2`！
   * **防长任务提前过期**：心跳每续租一次 DB，顺便执行 `RENEW_SLOT_SCRIPT` 给自己的 ZSET 槽位续期。
   * **校验顺序坑（压测真实抓出的 Bug）**：必须 **先抢并发槽位 → 再扣 RPM → 再 CAS 抢租约**！绝不能先扣 RPM，否则排队任务每次被唤醒都会把 RPM 额度白白烧光！
3. **带 Watchdog 自动续期的分布式仓库锁（解决 Q35）**
   * [RedisDistributedLock.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisDistributedLock.java) 集齐三要素：
     * 加锁：`SET key uuid NX PX leaseMs`；
     * 续期：后台守护线程每 `leaseMs / 3` 执行 Lua 脚本，仅当 `GET key == uuid` 时 `PEXPIRE`，解决长耗时 `git merge` 锁超时失效；
     * 解锁：`finally` 先取消守护线程，再执行 Lua `Compare-and-DEL` 防止误删别人锁；且 `prepareWorktree` 参数保证 `waitTimeout(35s) > leaseTime(12s)`，即使持锁节点被 `kill -9`，等待线程也能平滑度过 TTL 零失败接管！

**动手例 11 · 算一遍旧 Worker 迟到的 `finally`**

项目 7 的并发上限设为 1。`Run 501` 第一次执行用 token `1`，占用 `run:501:t1`。控制面确认回收成功后清理 `t1`，新 Worker 重试成功，Redis 里现在只有 `run:501:t2`。

1. 旧 Worker 恢复并进入 `finally`，对 `run:501:t1` 执行 `ZREM`，删除数为 `0`。
2. `run:501:t2` 仍占一个名额，`ZCARD = 1`。另一条 Run 暂时拿不到槽位。
3. 新 Worker 执行结束并释放 `run:501:t2` 后，`ZCARD = 0`。下一条 Run 才有空位可申请。

**停一下想想**。如果成员名只有 `run:501`，第 1 步会删掉谁的槽位？再对照第 2 步，判断什么时候会出现两个执行同时占用一份配额。 [RedisRateLimiter.java](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisRateLimiter.java)

---

### 模块 5：MySQL 并发一致性与调度公平性
1. **跨项目轮询公平派发（解决 Q16 队首阻塞）**：
   * `SELECT id FROM (SELECT id, ROW_NUMBER() OVER (PARTITION BY project_id ORDER BY id ASC) AS rn FROM af_run WHERE status='READY' AND (next_retry_at IS NULL OR next_retry_at <= NOW())) ranked ORDER BY rn ASC, id ASC LIMIT #{limit}`
   * 再配合预算耗尽时 `deferReadyRun(runId, 60)` 退避，确保 1 个满载或欠费的项目永远堵不死其他正常项目。
2. **项目行锁串行化同项目的排期检查（对应 Q29、Q30）**。
   * 创建时先锁项目再读取任务图。编辑、手动启动和删除先定位项目，在 `READ_COMMITTED` 事务中拿到同一条项目行锁后，再加载真实任务并做检查。项目行锁提供判断顺序，隔离级别让后续查询能读取前一事务已提交的结果，参见示例 2。
3. **乐观锁防排期覆盖（HTTP 409）**：
   * `UPDATE af_schedule_task SET ..., version = version + 1 WHERE id = #{id} AND version = #{version}`，多人同时拖日历卡片时后提交者返回 `409 Conflict` 提示刷新。
4. **`current_run_id` 条件更新 + 取消返回值强校验（解决 Q27 & Q28）**：
   * Task 状态回写全部带 `WHERE id = #{taskId} AND current_run_id = #{runId}`；
   * `cancelRun` 必须检查 `runMapper.cancelRun(runId) == 1`，拒绝取消已 `SUCCEEDED` 的历史 Run，防止误把成功任务改回 `CANCELLED`。

---

### 模块 6：Git Worktree + Docker 沙箱 + 静默挂起看门狗
1. **隔离策略**：
   * 每个任务在 `D:/rilixiangmu01/workspaces/project-{pid}/run-{runId}` 挂载独立 Worktree 与独立分支 `agent/task-{tid}-run-{rid}`；
   * Docker 模式挂载 `-v <worktree>:/workspace`，设置非 root 用户 + `--cpus=2 --memory=2g --pids-limit=256`，并打上 `agentflow.run_id` 与 `agentflow.lease_token` 双标签便于按代际清理孤儿容器；
   * **诚实边界**：本机 Docker 未开时自动降级 `LOCAL_CLAUDE` 仅提供工作目录/分支版本隔离，生产环境必须强制 `execution-mode=DOCKER`。
2. **独立非阻塞 Watchdog 解决 `readLine()` 永久阻塞（解决 Q41）**：
   * 经典 Java 进程坑：把超时判断写在 `while ((line = reader.readLine()) != null)` 循环内部，如果子进程死锁**一个字节都不输出**，`readLine()` 会永远阻塞，超时永远不会触发！
   * 我们的修复：在 [AgentExecutionEngine.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/AgentExecutionEngine.java) 和 [GitWorktreeManager.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/GitWorktreeManager.java) 中挂载独立 `ScheduledExecutorService` Watchdog——到 `timeoutSeconds` 或每 2 秒轮询 `shouldStop` 为 true 时，直接用 `process.descendants().forEach(ProcessHandle::destroyForcibly)` 自底向上强杀整棵子进程树，管道关闭瞬间立即唤醒阻塞的 `readLine()`！

---

### 模块 7：Agent 协议级实时治理（真实踩坑最出彩的一块！）
* **协议解析**：Claude Code CLI 加上 `--output-format stream-json --verbose` 会按行吐出 NDJSON（每行一条 JSON：`system/init` 含 `session_id`、`assistant` 含 `thinking`/`text`/`tool_use`/`usage`、`user` 含 `tool_result`/`is_error`、`result` 含总费用与总结）。
* **Turn 级等效 Token 预算熔断（避过真实线上大坑！）**：
  * 坑 1：同一轮回复含多个内容块时，多行 NDJSON 重复携带同一个 `message.id` 的 `usage`，直接累加会算多 3~4 倍 → 用 `Set<String> countedMessageIds` 按 `message.id` 去重！
  * 坑 2：用于熔断的预算口径与原始 Token 口径不同。代码用 `rawIn + cacheCreate + cacheRead / 10 + outTok` 折算阈值。这里的 `0.1` 是实现中的权重，账单仍取决于模型、供应商和实际请求。
  > **📌 示例 7：一轮真实 Claude Code `stream-json` 报文为什么会被“错误算法”误杀？**
  >
  > 假设本任务预算 `maxBudgetTokens = 80,000`。第 1 轮 AI 回复同时包含思考、调工具、文字 3 个内容块，CLI 吐出 3 行 NDJSON（注意 `id` 全是 `"msg_01"`）：
  > ```json
  > {"type":"assistant","message":{"id":"msg_01","usage":{"input_tokens":500,"cache_read_input_tokens":30000,"output_tokens":200},"content":[{"type":"thinking","thinking":"先检查已有测试"}]}}
  > {"type":"assistant","message":{"id":"msg_01","usage":{"input_tokens":500,"cache_read_input_tokens":30000,"output_tokens":200},"content":[{"type":"tool_use","name":"Read","input":{"file_path":"login-test.txt"}}]}}
  > {"type":"assistant","message":{"id":"msg_01","usage":{"input_tokens":500,"cache_read_input_tokens":30000,"output_tokens":200},"content":[{"type":"text","text":"已检查测试文件"}]}}
  > ```
  > * **❌ 修复前（直接累加）**：3 行都算一遍，且缓存 1:1 计费 = `3 × (500 + 30000 + 200) = 92,100 > 80,000` → **刚跑第 1 轮就被误熔断强杀！**
  > * **修复后**。按 `message.id` 计一次，等效用量为 `500 + 30000 / 10 + 200 = 3,700`。后续两行仍可产生展示事件，但不会用同一条消息重复累计预算，本例未超预算。
* **超预算强杀的兜底部分结算（解决 Q45）**：
  * 如果进程提前结束，最终 `result` 可能拿不到。退出路径尝试把已观察的输入和输出用量，以 `run-<id>-att-<att>-partial` 为键写入 `af_usage`。未产生输出、写入失败或 Worker 意外退出仍可能漏记。
* **工具死循环熔断**：单 Run 工具调用总数超过 `40` 次或连续工具报错 `is_error=true` 达到 `5` 次（成功后归零），立即熔断强杀止损。

---

### 模块 8：实时协作通信与安全鉴权
1. **`afterCommit` + Redis Pub/Sub + 分页水位去重 SSE（解决 Q50 & Q51）**：
   * 事件先写入 MySQL `af_agent_event`（自增 `id` 作 `Last-Event-ID`），再在 `TransactionSynchronization.afterCommit()` 中发 Redis Pub/Sub，防止未提交脏读；
   * **断线重连携带 `Last-Event-ID` 时**：[SseBrokerService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-server/src/main/java/cn/agentflow/server/sse/SseBrokerService.java) 的 `EmitterSession` 先缓存回放期间到达的实时消息，再用 `while` 循环每页 200 条（上限 5000）分页拉取 MySQL 补齐，最后把缓冲队列按 ID 排序合并并通过 `AtomicLong lastSentId` 严格去重单调下发（只发 `id > lastSentId`）。
  > **📌 示例 8：重连回放 250 条已入库事件，收到实时广播时如何处理重复？**
  > 1. 网页端最后收到 `id = 10` 后断网；断网期间后端产生 `id = 11..260`（共 250 条）写入 MySQL。
  > 2. 网页端恢复重连，请求头自动带 `Last-Event-ID: 10`。服务端创建 `EmitterSession(lastSentId=10, replaying=true)`。
  > 3. **回放第 1 页**：查 MySQL `id > 10 LIMIT 200` → 下发 `11..210`（`lastSentId` 推至 `210`）。
  > 4. **收到重叠广播**。Redis 延迟到达的 `id = 250` 在回放期间进入缓冲，等待发送。
  > 5. **回放第 2 页**。执行 `id > 210 LIMIT 200`，查到并下发 `211..260`。不足 200 条，本轮历史查询结束。假设 `261` 在第 2 页查询结束后才写入数据库，且广播赶在回放结束前到达，它也进入缓冲。
  > 6. **合并缓冲并切实时流**。把 `[250, 261]` 按 ID 排序。`250 <= lastSentId(260)`，跳过这条重复记录。`261 > 260`，下发并推进游标到 261。这个例子展示的是回放与实时消息重叠时的处理。当前回放上限为 5000 条，跨事务提交乱序、实时广播丢失也需要分别讨论。
2. **JWT + ThreadLocal + RBAC（解决 Q55–Q58）**：
   * `JwtAuthInterceptor` 验签后写入 `ThreadLocal`（`AuthContext`），并在 `afterCompletion` 强制 `clear()` 防线程池内存泄漏和串号；
   * `ADMIN` 角色拥有批准合并权限，普通 `MEMBER` 请求批准合并时返回 403。打回接口允许已登录成员提交意见。
   * 诚实边界：当前为单团队共享空间模型，尚未做“按项目成员表隔离的对象级授权（IDOR）”与 KMS 密钥托管，面试时主动点出并给出 `af_project_member` 表 + LLM Gateway 演进方案。

---

## 七、核心数据库与源码逐行精读

基础薄弱最怕“只背概念、一打开代码两眼一抹黑”。这一章带你**直接对着我们仓库里的真实代码逐行读懂**，每一段都配有中文白话注释与源码跳转链接！

### 7.1 7 张业务表关系与索引设计（[mysql-agentflow.sql](file:///d:/rilixiangmu01/AgentFlow/sql/mysql-agentflow.sql)）

```mermaid
erDiagram
    af_project ||--o{ af_schedule_task : "1对多(项目下多个排期)"
    af_member ||--o{ af_schedule_task : "创建人"
    af_schedule_task ||--o{ af_run : "1对多(打回/周期产生多次Run)"
    af_run ||--o{ af_agent_event : "1对多(流式执行轨迹)"
    af_run ||--o{ af_usage : "1对多(Token与费用账本)"
    af_run ||--o{ af_approval_log : "1对多(审批/打回审计)"
```

**面试必问：这几个核心索引为什么这样建？（最左前缀原则实战！）**
1. `af_schedule_task.idx_status_schedule (status, scheduled_at)`：
   * 服务于控制面每 10s 查到期任务：`WHERE status IN ('SCHEDULED','PENDING_DEPS') AND scheduled_at <= NOW()`，等值/IN 列放前、范围列放后，避免全表扫描。
2. `af_run.uk_run_idempotency (idempotency_key)`（唯一索引）：
   * 配合 `INSERT IGNORE INTO af_run`，保证定时巡检/重试/并发激活时同一周期只创建 1 条 `af_run`。
3. `af_run.idx_run_status_retry (status, next_retry_at)`：
   * 服务于派发查询 `WHERE status='READY' AND (next_retry_at IS NULL OR next_retry_at <= NOW())`。
4. `af_run.idx_run_status_lease (status, lease_until)`：
   * 服务于控制面租约过期回收 `WHERE status='RUNNING' AND lease_until < NOW()`。
5. `af_agent_event.idx_event_project_id (project_id, id)`：
   * 支持 SSE 断线分页补发 `WHERE project_id = ? AND id > ? ORDER BY id ASC LIMIT 200` 的范围查找。当前查询是 `SELECT *`，完整事件字段通常还需要回表，执行计划应以实际 `EXPLAIN` 为准。
6. `af_usage.uk_usage_request (request_id)`（唯一索引）：
   * 确定性幂等键 `run-<id>-att-<att>-final/partial` 配合唯一索引，使同一个键的记录不会重复插入。`final` 与 `partial` 是两个键，由执行路径控制选择。

**动手例 12 · 怎么识别重复用量和独立用量？**

假设 `Run 501` 的第 1 次执行被熔断，程序在退出路径中以 `run-501-att-1-partial` 记录已观测到的 800 个输入 Token 和 200 个输出 Token。如果同一条 `partial` 记录再次插入，唯一索引使账本仍只有一条。另一条 `Run 502` 正常拿到 `result`，写入 `run-502-att-1-final`，结算 1,100 个 Token。两条记录的账面用量合计 2,100 个 Token。

如果 Worker 在兜底写账前被直接终止，`partial` 可能来不及落盘。同一代的 `final` 和 `partial` 是不同的键，当前代码依靠执行路径择一结算。 [CodingRunOrchestrator.java](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java)

---

### 7.2 八段最核心源码逐行精读

#### 精读 1：跨项目公平派发 + 确定性代际 CAS 租约（[AfRunMapper.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfRunMapper.java)）
```sql
-- ① 窗口函数公平派发（防单项目队首阻塞）
SELECT id FROM (
  SELECT id,
         ROW_NUMBER() OVER (PARTITION BY project_id ORDER BY id ASC) AS rn  -- 每个项目内部按 id 从 1 开始编号
  FROM af_run
  WHERE status = 'READY'
    AND (next_retry_at IS NULL OR next_retry_at <= NOW())                   -- 跳过还在指数退避中的任务
) ranked
ORDER BY rn ASC, id ASC LIMIT #{limit};                                     -- 先取所有项目的第1名，再取第2名，天然公平！

-- ② 确定性代际 CAS 抢占（防双抢 + 消灭 claim 后二次查库读错 token）
UPDATE af_run
SET status = 'RUNNING',
    lease_token = lease_token + 1,                                          -- 代际单调递增，调用方确定拥有 expected+1
    lease_owner = #{workerId},
    lease_until = DATE_ADD(NOW(), INTERVAL #{leaseSeconds} SECOND),         -- 统一用 DB 服务端时间 NOW()
    attempt_no = attempt_no + 1,
    next_retry_at = NULL,
    started_at = IFNULL(started_at, NOW()),
    version = version + 1
WHERE id = #{runId}
  AND status = 'READY'                                                      -- 只有 READY 才能被抢
  AND version = #{expectedVersion}                                          -- 乐观锁防并发修改
  AND lease_token = #{expectedLeaseToken};                                  -- 精确绑定代际！

-- ③ 心跳续租 & 终态回写（双重门禁：代际 + 未过期）
UPDATE af_run
SET lease_until = DATE_ADD(NOW(), INTERVAL #{leaseSeconds} SECOND)
WHERE id = #{runId}
  AND status = 'RUNNING'
  AND lease_token = #{leaseToken}                                           -- 必须是本代际
  AND lease_until >= NOW();                                                 -- 租约过期哪怕还没回收也绝不给续！
```

#### 精读 2：执行主循环、心跳单调时钟自杀与实时熔断（[CodingRunOrchestrator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java)）
```java
// Step 1: 项目日预算检查，耗尽则延迟 60s 退避，不反复占分片空转
if (todayUsed >= project.getDailyTokenLimit()) {
    runMapper.deferReadyRun(runId, 60);
    return false;
}

// Step 2: 确定性算出本轮 Fencing Token（不需要 claim 后再查库猜！）
long expectedLeaseToken = run.getLeaseToken() == null ? 0L : run.getLeaseToken();
final long leaseToken = expectedLeaseToken + 1L;
final int attemptNo = (run.getAttemptNo() == null ? 0 : run.getAttemptNo()) + 1;

// Step 3: 顺序极其关键！先抢带代际的并发槽位 -> 再扣滑动窗口 RPM -> 再 CAS 抢租约
if (!rateLimiter.tryAcquireConcurrencySlot(project.getId(), runId, leaseToken, project.getMaxConcurrentRuns())) {
    return false; // 并发已满直接返回，一滴 RPM 都不浪费！
}
if (!rateLimiter.tryAcquireRpm(project.getId())) {
    rateLimiter.releaseConcurrencySlot(project.getId(), runId, leaseToken); // RPM 超限，归还刚抢的槽位
    return false;
}
int claimed = runMapper.claimLeaseCas(runId, run.getVersion(), expectedLeaseToken, workerId, leaseSeconds);
if (claimed != 1) {
    rateLimiter.releaseConcurrencySlot(project.getId(), runId, leaseToken); // CAS 没抢过别人，归还槽位
    return false;
}

// Step 4: 心跳线程（用 System.nanoTime() 单调时钟防 NTP 校时干扰）
final AtomicLong lastRenewSuccessNanos = new AtomicLong(System.nanoTime());
heartbeat.scheduleAtFixedRate(() -> {
    try {
        int updated = runMapper.renewLease(runId, leaseToken, leaseSeconds);
        if (updated == 1) {
            lastRenewSuccessNanos.set(System.nanoTime());
            rateLimiter.renewConcurrencySlot(project.getId(), runId, leaseToken); // 同步给 Redis 槽位续命！
        } else {
            leaseLost.set(true);                 // 续租失败（被取消或被回收）-> 立刻自杀
            executionEngine.stopRun(runId);
        }
    } catch (Exception e) {
        long elapsed = System.nanoTime() - lastRenewSuccessNanos.get();
        if (elapsed >= Math.max(TimeUnit.SECONDS.toNanos(1), leaseDurationNanos - safetyMarginNanos)) {
            leaseLost.set(true);                 // DB 断网超过本地租约安全线 -> 强制自杀防脑裂！
            executionEngine.stopRun(runId);
        }
    }
}, renewSec, renewSec, TimeUnit.SECONDS);

// Step 5: 流式解析回调里按 message.id 去重计费 + 实时熔断
boolean firstForMsg = parsed.getMessageId() == null || countedMessageIds.add(parsed.getMessageId());
if (firstForMsg) {
    streamingRawInputTokens.addAndGet(Math.max(0L, parsed.getInputTokens()));
    streamingRawOutputTokens.addAndGet(Math.max(0L, parsed.getOutputTokens()));
    long acc = streamingEffectiveTokens.addAndGet(Math.max(0L, parsed.getEffectiveBudgetTokens()));
    if (task.getMaxBudgetTokens() != null && acc > task.getMaxBudgetTokens()) {
        if (circuitBreakReason.compareAndSet(null, reason)) { // CAS 保证只触发一次熔断
            executionEngine.stopRun(runId);                   // 毫秒级强杀沙箱止损！
        }
    }
}

// Step 6: 退出后如果因为强杀/取消没收到 finalResult，兜底把流式累计 Token 写入账本防漏记
settleFallbackUsageIfNeeded(..., "run-" + runId + "-att-" + attemptNo + "-partial");

// Step 7: finally 块只释放自己的代际槽位 + 立即唤醒排队中的 READY 任务（补位延迟 18s -> 1s！）
finally {
    heartbeat.shutdownNow();
    rateLimiter.releaseConcurrencySlot(project.getId(), runId, leaseToken);
    if (!runMapper.findReadyRunIds(1).isEmpty()) {
        eventPublisher.publishDispatchSignal(0L);
    }
}
```

#### 精读 3：先 CAS 后按代际清理回收 & `MERGING` 崩溃对账（[ReconciliationService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java)）
```java
// ① 毒丸判定：连续失联 >= maxAttempts(3) 次直接死信 FAILED，防无限重试拖垮集群
if (attempts >= maxAttempts) {
    int dl = runMapper.markDeadLetterExpiredLease(run.getId(), expiredToken, reason);
    if (dl != 1) continue;                       // ★ 先 CAS！失败说明 Worker 刚续租成功或被别人回收，绝不误杀！
    cleanupExpiredGenerationResources(run, expiredToken);
    taskMapper.updateStatusIfCurrentRun(run.getTaskId(), run.getId(), TaskStatus.FAILED.name());
    continue;
}

// ② 正常回收：首次失败快速退避 2s 保障高可用，后续 10s -> 30s -> 90s 指数退避
int updated = runMapper.reclaimExpiredLeaseWithBackoff(run.getId(), expiredToken, backoffSec);
if (updated != 1) continue;                      // ★ 只有 CAS 唯一胜出者才能继续清理！

// ③ 按精确代际 (runId + expiredToken) 清理孤儿容器与 Redis 槽位，绝不碰新 attempt
executionEngine.reclaimOrphanContainers(run.getId(), expiredToken);
rateLimiter.releaseConcurrencySlot(run.getProjectId(), run.getId(), expiredToken);

// ④ MERGING 崩溃对账：扫描超时 >90s 的 MERGING，以 Git 真相为准幂等恢复
boolean merged = worktreeManager.isBranchMergedInto(repoPath, baseBranch, run.getBranchName());
if (merged) {
    // 分支已合入主干 -> 幂等补全 DB 状态为 SUCCEEDED + 写审计日志
} else {
    // 分支未合入 -> 回退 WAITING_APPROVAL 允许重新审批
}
```

#### 精读 4：Redis Lua 真滑动窗口 & 代际并发槽位（[RedisRateLimiter.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisRateLimiter.java)）
```lua
-- 真 ZSET 滑动窗口 RPM 脚本（拒绝请求绝不写入，不污染窗口！）
local key = KEYS[1]
local nowMs = tonumber(ARGV[1])
local windowMs = tonumber(ARGV[2])      -- 60000ms
local limit = tonumber(ARGV[3])         -- 120
local member = ARGV[4]                  -- nowMs-uuid 保证成员唯一

redis.call('ZREMRANGEBYSCORE', key, '-inf', nowMs - windowMs) -- 1. 踢出 60 秒前的旧记录
if redis.call('ZCARD', key) >= limit then                     -- 2. 先判满再决定是否写入
  return 0
end
redis.call('ZADD', key, nowMs, member)                        -- 3. 通过才写入
redis.call('PEXPIRE', key, windowMs + 5000)                   -- 4. 顺手延寿防内存泄漏
return 1
```
```lua
-- 代际并发槽位抢占脚本（member = "run:10:t1"）
redis.call('ZREMRANGEBYSCORE', key, '-inf', nowMs)            -- 1. 自动清理崩溃节点的过期僵尸槽位
if redis.call('ZSCORE', key, member) then return 0 end        -- 2. 同代际已被抢则拒绝并发重入
if redis.call('ZCARD', key) >= maxSlots then return 0 end     -- 3. 达到项目并发上限直接拒绝
redis.call('ZADD', key, expireAtMs, member)                   -- 4. 写入槽位并绑定过期时间戳
redis.call('PEXPIRE', key, expireAtMs - nowMs + 60000)
return 1
```

#### 精读 5：类 Redisson 看门狗分布式锁（[RedisDistributedLock.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisDistributedLock.java)）
```java
// 1. 自旋抢锁（SET NX PX）
Boolean ok = redisTemplate.opsForValue().setIfAbsent(lockKey, token, leaseTime);

// 2. 抢锁成功立刻挂载 Watchdog，每 leaseTime/3 自动续期（仅当 VALUE == 自己的 token）
ScheduledFuture<?> watchdog = watchdogExecutor.scheduleAtFixedRate(() -> {
    redisTemplate.execute(RENEW_SCRIPT, List.of(lockKey), token, String.valueOf(leaseMs));
}, renewPeriodMs, renewPeriodMs, TimeUnit.MILLISECONDS);

// 3. 执行临界区（git worktree add / git merge），finally 必停 Watchdog + Lua 安全解锁
try {
    return action.get();
} finally {
    watchdog.cancel(false);
    redisTemplate.execute(UNLOCK_SCRIPT, List.of(lockKey), token);
}
```

#### 精读 6：项目行锁防写偏斜 + Kahn 算法判环（[ScheduleTaskService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ScheduleTaskService.java) & [DagValidator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/DagValidator.java)）
```java
// 排期编辑在 READ_COMMITTED 事务里执行。先定位项目，拿锁后读完整 Task。
Long projectId = taskMapper.findProjectId(taskId);
projectMapper.lockByIdForUpdate(projectId);
AfScheduleTask current = taskMapper.findById(taskId);
List<AfScheduleTask> projectTasks = taskMapper.findByProjectId(current.getProjectId());
dagValidator.validateNoCycle(projectTasks, taskId, req.getDependsOnTaskIds()); // O(V+E) Kahn 拓扑排序

// 乐观锁提交，防多人同时编辑同一排期任务互相覆盖
int affected = taskMapper.updateWithVersion(current);
if (affected != 1) throw new OptimisticLockConflictException(...); // 全局异常处理器转成 HTTP 409
```

#### 精读 7：审批合并事务边界与强校验取消（[ApprovalService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java)）
```java
// 1. 先 CAS 抢合并权（防两个管理员同时点批准合并！）
int locked = runMapper.casUpdateApprovalState(runId, "WAITING_APPROVAL", "MERGING", reviewerId, comment);
if (locked != 1) throw new IllegalStateException(...);

// 2. 事务外执行 Git Merge（带看门狗锁，绝不在 DB 事务里长时间占连接！）
commitSha = worktreeManager.mergeBranch(...); // 若冲突自动 git merge --abort 并把状态回退 WAITING_APPROVAL

// 3. TransactionTemplate 编程式原子事务落库（避免 @Transactional 同类自调用失效！）
transactionTemplate.execute(status -> {
    runMapper.casUpdateApprovalState(runId, "MERGING", "SUCCEEDED", reviewerId, comment);
    taskMapper.updateStatusIfCurrentRun(task.getId(), runId, "SUCCEEDED");
    approvalLogMapper.insert(...);
    // 若为 CRON 周期任务，自动计算下一次触发时间滚回 SCHEDULED
    eventPublisher.publish(...); // 注册了 afterCommit 钩子，事务真正提交后才推 Redis！
});

// 4. 取消任务强校验：对已 SUCCEEDED 的历史 Run 调用 cancelRun 会返回 0 并抛错，绝不误改 Task 状态！
int affected = runMapper.cancelRun(runId);
if (affected != 1) throw new IllegalStateException("当前 Run 已处于终态，无法取消");
```

#### 精读 8：静默挂起子进程看门狗 & SSE 分页水位去重（[AgentExecutionEngine.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/AgentExecutionEngine.java) & [SseBrokerService.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-server/src/main/java/cn/agentflow/server/sse/SseBrokerService.java)）
* **Watchdog**：在 `reader.readLine()` 阻塞前，向 `processWatchdog` 提交两个任务——① `timeoutSec` 后触发 `terminateRun` 强杀进程树；② 每 2s 轮询 `shouldStop` 检测 DB 取消或租约丢失。
* **SSE `EmitterSession`**：新连接带 `Last-Event-ID` 时先设 `replaying=true`（期间到达的实时消息暂存内存 `buffer`），循环分页从 MySQL 拉取全部漏掉事件（每页 200 条、上限 5000），再把 `buffer` 按 ID 排序合并并通过 `lastSentId` 去重下发，最后切为直推。

---

### 7.3 自己动手跑一遍自动化测试（最快的熟悉代码方式！）
在仓库根目录打开 PowerShell。后端使用 JDK 17 和 Maven，前端使用 Node.js 和 npm。若 Maven 找不到本仓库构建的调度依赖，参考 CI 的前置构建步骤。下面两组命令分别运行后端和前端测试。 [CI 配置](../.github/workflows/agentflow-ci.yml)
```powershell
mvn -f agentflow/pom.xml test

Push-Location agentflow/agentflow-web
npm ci
npm test
Pop-Location
```
可以结合以下测试阅读。模拟 Mapper 的单测验证分支和状态迁移，启用 MySQL 集成测试后还可以验证事务可见性与周期依赖的放行规则。
1. [CodingRunOrchestratorSafetyTest.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/test/java/cn/agentflow/core/sandbox/CodingRunOrchestratorSafetyTest.java)（确定性 token、心跳 DB 断网自杀、超预算部分结算、预算耗尽退避）
2. [ReconciliationAndApprovalSafetyTest.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/test/java/cn/agentflow/core/service/ReconciliationAndApprovalSafetyTest.java)（先 CAS 后清理不误杀、取消已成功 Run 被拒、防重复启动、`MERGING` 崩溃对账）
3. [AgentExecutionEngineWatchdogTest.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/test/java/cn/agentflow/core/sandbox/AgentExecutionEngineWatchdogTest.java)（20 秒静默挂起子进程被 2 秒看门狗强杀）
4. [SseBrokerServiceTest.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-server/src/test/java/cn/agentflow/server/sse/SseBrokerServiceTest.java)（超 200 条事件分页补发与去重）
5. [ScheduleTaskBusinessRulesTest.java](../agentflow/agentflow-core/src/test/java/cn/agentflow/core/service/ScheduleTaskBusinessRulesTest.java)（编辑时间、Cron 和删除保护）与 [ReconciliationDueTaskPaginationTest.java](../agentflow/agentflow-core/src/test/java/cn/agentflow/core/service/ReconciliationDueTaskPaginationTest.java)（依赖等待、分页和过期候选处理）。
6. [ScheduleTaskMySqlConcurrencyTest.java](../agentflow/agentflow-core/src/test/java/cn/agentflow/core/service/ScheduleTaskMySqlConcurrencyTest.java) 需要显式设置 `AGENTFLOW_TEST_MYSQL_URL`，指向独立的本机测试库 `jdbc:mysql://127.0.0.1:<port>/agentflow_business_test`。给该库加载 `sql/mysql-agentflow.sql` 中的 7 张业务表 DDL。该测试使用专用本地测试实例的 `root` 空密码，不应指向日常库。
7. [ReconciliationCronRecoveryTest.java](../agentflow/agentflow-core/src/test/java/cn/agentflow/core/service/ReconciliationCronRecoveryTest.java) 覆盖 CRON 恢复后的下一期、历史 Run 恢复时保留新排期，以及普通单次任务恢复。
8. [CronDependencyMySqlTest.java](../agentflow/agentflow-core/src/test/java/cn/agentflow/core/service/CronDependencyMySqlTest.java) 使用同一测试库，验证正常审批与崩溃恢复重排后都能激活下游，同时检查手动启动、多前置依赖、下一期到点和重复巡检。

---

## 八、高频面试问答、现场手写题与 7 天通关计划

### 8.1 3 分钟黄金自我介绍（已同步全部业内标准专业术语！）
> “面试官您好，我重点介绍一下 **AgentFlow**——我针对团队多任务异步使用 AI 的协作痛点，独立设计并落地的**分布式 AI Agent 异步编排与协同调度平台**。
>
> 团队日常交给 AI 做的包括代码模块开发、技术文档整理、实验分析与周期巡检等。单机 CLI 工具无法预约错峰、多人共享仓库易写冲突、跨任务依赖缺门禁，而且长任务执行黑盒容易死循环烧钱。
>
> 我负责的是排期、依赖、执行和审批之间的业务编排，采用控制面与执行面分离的架构。
> 1. **调度与恢复**。我把轻量巡检与长时间的 Agent 执行放在不同 Worker 组。业务判断决定是否生成 READY Run，调度器把候选 Run 投递到执行节点，数据库 CAS 和代际令牌实际约束领取与终态回写。历史 100 任务 Mock 演练强杀了一个 Worker，最后记录 100 条待审。
> 2. **分布式限流与一致性**：用 **Redis + Lua** 实现**滑动窗口限流**、**租约绑定的防泄露分布式信号量**以及带 **Watchdog 自动续期**的分布式仓库锁；针对 Git 合并与数据库跨系统一致性，设计了**二阶段中间态（`MERGING`）+ `TransactionTemplate` 编程式事务 + 定时异步对账补偿**机制。
> 3. **隔离与运行时治理**。Git Worktree 给各个 Run 提供各自的工作目录，Docker 限制执行资源。执行时解析 CLI 输出，遇到预算超限、工具循环和静默超时就尝试停止任务。另一轮真实模型小样本中，4 个任务到待审的并发墙钟约 48 秒，各任务时长合计约 113 秒。
> 4. **协同编排与实时审批闭环**。我用 **Kahn 拓扑排序**校验依赖，引入项目行锁处理并发校验。审批合并会解锁下游，打回时保留原分支及评审意见。事件提交后推送给前端，断线时支持按 `Last-Event-ID` 分页补发。
>
> 您对里面哪一块比较感兴趣，我可以结合具体代码和踩坑细节展开讲。”

---

### 8.2 面试官必杀 Top 12 高频问答速记卡
> 更详尽的 72 题逐条应答可随时对照查阅：[INTERVIEWER_CHALLENGE_ANSWERS.md](file:///d:/rilixiangmu01/AgentFlow/docs/INTERVIEWER_CHALLENGE_ANSWERS.md)

1. **Q：你的并发量这么小（1 个团队几个任务），用分布式调度是不是过度设计？**
   * **答**。如果只有一人偶尔运行短任务，单机和简单队列就可以用。想支持多项目排期、独立配额和执行失联后接管时，才有理由分离控制与执行。每台主机能承载多少执行，要看 CPU、内存、磁盘和模型限频，再用实验确定。
2. **Q：Worker 假死 Full GC 70 秒后醒来，怎么保证绝对不覆盖新 Worker 的结果？**
   * **答**：四重防线——① `claimLeaseCas` 带 `expectedLeaseToken` 确定性绑定新 token；② 心跳连 DB 返回 0 或断网超过本地单调时钟 `System.nanoTime()` 安全期限强制自杀；③ `renewLease` / `completeWithFence` 全带 `WHERE lease_token = ? AND lease_until >= NOW()`；④ 并发槽位带代际 `run:id:tN`，旧 `finally` 绝不误删新槽位。
3. **Q：回收器扫到过期租约，万一 Worker 刚好续租成功或者新 attempt 已经启动了，会不会误杀？**
   * **答**：不会。我们严格**先执行 DB CAS 回收（带旧 `lease_token` 且 `lease_until < NOW()`）**，只有唯一返回 `1` 的控制器才清理资源，且清理容器过滤双标签 `run_id + 旧 lease_token`，清理槽位只删 `run:id:t旧Token`。
4. **Q：讲讲一个在本地实验或回归中发现的问题。它为什么出现，你如何验证修复？**
   * **示例 A（真实模型误熔断）**。检查流式输出，发现同一 `message.id` 在多内容块重复带用量。按消息去重，并单独折算缓存读取用量。读者可用示例 7 的报文手算对比，面试时再说明自己能提供哪些实验记录。
   * **Bug B（槽位补位延迟 18s）**：前 3 个完成释放槽位后第 4 个等了 18s 才启动 → `finally` 释槽后发现有 `READY` 立刻发唤醒信号 → 复测补位延迟 **18s → 1s**。
   * **Bug C（100 并发压测第 1 轮暴露 RPM 误消耗）**：先扣 RPM 再抢并发槽位导致排队任务反复唤醒烧光 120 RPM → 调换为先抢槽位再扣 RPM + 升级真 ZSET 滑动窗口。
   * **Bug D（100 并发 + `kill -9` 暴露 Git 锁超时倒挂 6% 失败）**：原 `leaseTime=30s > waitTimeout=15s`，持锁节点被杀后同仓并发任务必超时 → 改为 `lease=12s, wait=35s` 并加上看门狗续期，复测 **100/100 零失败**。
5. **Q：如果两个并发请求同时加边 `A→B` 和 `B→A`，乐观锁能防成环吗？**
   * **答**。单行乐观锁只能保护各自修改的任务记录。同项目行锁让两次修改先后校验，`READ_COMMITTED` 让后一个请求取得锁之后读到前一个请求提交的图。真实 MySQL 用例先复现了 RR 下的成环，再验证修复后的拒绝路径，参见示例 2。
6. **Q：Git 合并成功但写数据库 `SUCCEEDED` 前服务挂了怎么办？**
   * **答**：先 CAS 进中间态 `MERGING` → 事务外做 `git merge` → 成功后用 `TransactionTemplate` 原子写 Run/Task/审批日志；如果写库前宕机，`control-worker` 的 `reconcileStuckMergingRuns` 会对超时 `MERGING` 任务调用 `git merge-base --is-ancestor` 查真相，已合则补齐 `SUCCEEDED`，未合则回退 `WAITING_APPROVAL`。
7. **Q：Redis Pub/Sub 不持久化丢消息怎么办？**
   * **答**：从不把 Pub/Sub 当可靠 MQ——SSE 靠 MySQL `af_agent_event` + 分页 `Last-Event-ID` 水位去重补发；强杀靠 MySQL `CANCELLED` + 2s Watchdog 轮询兜底；事件唤醒靠 30s 低频 Cron 兜底。
8. **Q：子进程死锁不吐一行日志，`readLine()` 卡死了 600s 超时还能生效吗？**
   * **答**：以前有这个坑，已修复！现在在 `AgentExecutionEngine` 和 `GitWorktreeManager` 都挂载了独立的非阻塞 `ScheduledExecutorService` Watchdog，到超时或 2s 轮询发现取消直接强杀进程树，打断 `readLine()` 阻塞（有专门的 `AgentExecutionEngineWatchdogTest` 验证）。
9. **Q：超预算强杀时收不到最终 `result` 行，Token 账本是不是漏记了？**
   * **答**：已修复！流式阶段持续累加原始输入/输出 Token，异常/熔断/取消退出若未记录 `final`，兜底用确定性幂等键 `run-<id>-att-<att>-partial` 写入 `af_usage`。
10. **Q：断线期间超过 200 条 SSE 事件怎么补全？**
    * **答**：`SseBrokerService` 已升级为 `while` 循环分页回放（每页 200、上限 5000），且单连接 `EmitterSession` 在回放期间缓存实时消息、追平后排序并用 `lastSentId` 去重单调下发。
11. **Q：多机部署时本地 Git Worktree 与 Docker `--resume` 有什么局限？**
    * **答**：诚实承认当前是同机多进程共享本地目录原型。跨物理机生产演进方案：① Worker 按需从 Remote Git Server `clone/fetch` 并定期推送 checkpoint 分支；② Docker 挂载持久化 Session 卷/PVC 保存 `.claude` 会话历史；③ 接入统一 LLM Gateway 做逐轮 API 限频、密钥托管与 Redis 预算预占-结算。
12. **Q：压测报告的“100 并发”和“2.35x”具体怎么测的？**
    * **答**。历史 Mock 轮次在五个项目突发提交 100 个任务，槽位上限合计 40，采样峰值统计数据库 `RUNNING`。脚本断言强杀成功、100 条进入 `WAITING_APPROVAL` 且至少一条发生接管。另一轮真实模型任务的 `113 ÷ 48 ≈ 2.35` 描述执行时间的重叠程度。比较串行和并发吞吐还要做独立串行对照。

---

**动手例 13 · 看懂「100/100、峰值 39、2.35 倍」分别在测什么**

| 实验记录里的数字 | 应该怎么读 |
|---|---|
| 一次提交 100 个任务，5 个项目各设 8 个并发槽位 | 100 是提交任务数。槽位配置的合计上限为 `5 × 8 = 40`，实际并发还受 Worker 容量限制。 |
| 采样时最高有 39 条 `RUNNING`，100 条进入 `WAITING_APPROVAL` | 这轮采用 Mock。39 是数据库运行态的采样峰值，100 是进入待审批的数量。 |
| 另一轮真实模型任务耗时之和 113 秒，并发墙钟 48 秒 | `113 ÷ 48 ≈ 2.35` 衡量这次运行的重叠程度。要报告串行到并发的实测加速比，需要相同条件下的独立串行基线。 |

**停一下想想**。如果面试官问「这是不是 100 个真实容器同时跑，并全部完成合并？」，先说明执行模式、并发上限和统计截止状态，再指向脚本。 [混沌压测脚本](../scripts/test-100-chaos.ps1) · [真实模型脚本](../scripts/test-real-concurrency.ps1)

### 8.3 面试现场白板手写 4 件套（考前必默写！）
1. **3 条核心 CAS SQL**：`claimLeaseCas`、`renewLease`、`completeWithFence`（见 [7.2 精读 1](#精读-1跨项目公平派发--确定性代际-cas-租约afrunmapperjava)）。
2. **2 段核心 Redis Lua**：ZSET 滑动窗口 RPM、防泄露代际并发槽位（见 [7.2 精读 4](#精读-4redis-lua-真滑动窗口--代际并发槽位redisratelimiterjava)）。
3. **Kahn 拓扑排序判环**（15 行核心循环）：建 `inDegree` 与邻接表 `adj` → 入度 0 入队 → `while (!q.isEmpty())` 出队 `visited++` 并把邻居入度减 1（归 0 入队）→ 判断 `visited < totalNodes` 即有环（见 [DagValidator.java](file:///d:/rilixiangmu01/AgentFlow/agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/DagValidator.java#L71-L109)）。
4. **`TransactionSynchronizationManager.afterCommit` 模板**：判断 `isActualTransactionActive()`，在事务内注册 `TransactionSynchronization.afterCommit()` 回调发 Redis，非事务直接发。

---

### 8.4 七天第一轮学习计划

每天留约 90 到 120 分钟。某一天卡住时，可以把这一课拆成两次，优先完成当日的可检查产出。

| 天数 | 每日目标 | 实际练习 | 完成标准 |
|---|---|---|---|
| **Day 1** | 认清请求与状态 | 读课 1 和第 5 章的案例。画出浏览器、API、MySQL、Worker 和审批人的连线。 | 能解释创建成功、Run 生成和人工合入三个时间点。 |
| **Day 2** | 掌握 MySQL 基础 | 读课 2。手写一条按项目查询任务的 SQL，一条检查 `version` 的条件更新。 | 能定位 Task 101 和 Run 501，算出连续执行两次条件更新各影响几行。 |
| **Day 3** | 事务和依赖 | 读课 3。用纸模拟两次同时编辑，并手算 A → B 与 A ↔ B 的入度。 | 能分别解释行版本、项目行锁、读已提交和 Kahn 判环负责哪一层。 |
| **Day 4** | 进程、租约和 Redis 串起来 | 读课 4 与模块 2、4。画 A 过期、B 接管的时序，写下各自的 token 和槽位名。 | 能指出哪次 SQL 更新为 0，并解释旧槽位如何回收。 |
| **Day 5** | Git、容器与审批 | 读课 5。可在随机临时仓库做小实验，再看示例 10 的合并恢复。 | 能解释 commit、分支、Worktree、Diff 的关系，以及为什么数据库回滚不能撤销 Git。 |
| **Day 6** | 事件与验证 | 做课 6 的游标题，按课 7 和 7.3 阅读一个测试用例。 | 能说清事件落库、通知、断线补发的先后，以及该测试验证了什么。 |
| **Day 7** | 第一轮口试 | 先答 8.6，再从 8.5 抽三条。每条准备一个可展示的代码、日志或测试。 | 一分钟讲清正常流程，另用一分钟解释一个故障窗口和可验证边界。 |

### 8.5 按简历原句追问

下面按完整版与紧凑版简历里的主张出题。练习时，每段回答先讲一个具体业务动作，再用源码、测试、日志或交付产物说明做到哪一步。 [简历写法](RESUME_AND_INTERVIEW_GUIDE.md)

1. **「面向代码开发、技术文档、实验分析与周期巡检」**。选一个真实完成的任务，从谁发起、为何必须排期、何时审批到产物验收讲一遍。四类用例中哪些实际跑过？哪些只是接口能够承载？准备一份脱敏任务卡和验收结果。 [真实模型脚本](../scripts/test-real-concurrency.ps1)

2. **「控制面与执行面分离」**。如果我是两人团队，Cron、CLI、CI 和人工 PR 已经可用，为什么要引入独立调度器、两个 Worker 组和 Redis？什么规模或故障才值得承担这套维护成本？准备单机方案与当前方案的需求对比。

3. **「业务编排、Worker 分组与双数据源」**。哪个入口检查依赖？哪个组件投递作业？哪个 SQL 决定最终领取者？如果两个 Schema 共用一个 MySQL 实例，数据库故障时哪些功能受影响？准备调用链、数据源配置和个人变更记录。 [数据源配置](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/config/AgentFlowCoreConfig.java)

4. **「250ms 防抖、30s 兜底」**。为什么取这两个值？100 个事件在 300ms 内到来、两台 Server 同时收到信号，实际会触发多少次扫描？你测过启动延迟分布、扫库次数和重复触发吗？准备同负载下的前后对照。

5. **「跨项目轮询公平调度，消除队首阻塞」**。到期 Task 被未完成依赖卡住，与 READY Run 被某项目配额挡住，为什么是两处不同的队列？活跃项目数量大于分片批次时，窗口函数能保证有界等待吗？准备两个反例、查询计划和逐项目延迟。 [到期查询](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfScheduleTaskMapper.java) · [READY 分片查询](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfRunMapper.java)

6. **「分布式租约、Fencing Token、心跳续租」**。旧 Worker 从长暂停中恢复时，哪些 SQL 写入会被拒绝？已发出的模型请求、Git 工作区修改和容器操作分别受什么限制？如果控制面回收的是另一台物理机上的容器，你的验证覆盖到哪里？准备一张带时间点与 token 的故障时序。

7. **「自研 Redis 分布式锁，Watchdog 自动续期」**。如果续期连续失败、锁过期、原 Git 进程却还在运行，UUID 比较删除能保证什么？为什么没有直接采用现成实现？准备一条从 Redis 断连到 Git 结束的时序。 [锁实现](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisDistributedLock.java)

8. **「滑动窗口 RPM、Token 熔断与兜底结算」**。一个 Run 内有 20 次模型调用，会消耗几个调度 RPM 名额？两个 Run 同时看到相同的剩余项目预算，谁负责预占？强制结束后没收到的用量如何核对？准备按启动次数、实际供应商请求、原始 Token 和费用分别统计的记录。 [执行编排器](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java)

9. **「`MERGING` 中间态、事务和定时对账」**。Git 合并成功、写回前重启，系统怎么知道该重复哪个步骤？如果对账时 `main` 已更新了三次，审批日志里的 SHA 对应哪一次？周期任务恢复后能否进入下一期？准备展示正常路径和恢复路径各自的写入。 [审批服务](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java) · [对账服务](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java)

10. **「Git Worktree 隔离与管理员审批」**。两个 Agent 修改不同文件，却一起破坏接口契约。Git 顺利合并后，哪个环节能发现语义冲突？审批绑定的是什么内容，是否存在“看过的 Diff”与“实际合入的提交”不同？准备一组文本无冲突但业务不兼容的改动作为例子。

11. **「DAG 协同编排与 CRON 周期重排」**。A 审批后已经回到 `SCHEDULED`，B 怎么知道这次结果仍可使用？下一期刚到点、新 Run 尚未入队，B 又该怎么办？结合 5.4 节解释当前 Run、下一次预约时间、项目锁内复查三者各起什么作用。

12. **「分页 `Last-Event-ID` 续传」**。客户端没断线，但有一条 Redis 通知丢了，何时补齐？较小 ID 对应的事务先分配 ID、后提交，游标已经越过它时还会收到吗？准备分页、在线漏推、乱序提交三组不同验证结果。 [SSE 实现](../agentflow/agentflow-server/src/main/java/cn/agentflow/server/sse/SseBrokerService.java)

13. **「100/100、峰值 39、故障自愈」**。提交 100 个任务、最多 40 个配额、采样峰值 39、最终 100 条待审，四个数字各怎么得到？有多少条真的经历接管？Mock 注入能验证容器 GC 和模型账单吗？准备实验版本、逐 Run 轨迹、故障时间点和脚本断言。 [故障注入脚本](../scripts/test-100-chaos.ps1)

14. **「48 秒、约 2.35 倍」**。48 秒截至待审核还是最终合入？113 秒是独立串行跑出来的，还是并发运行中各任务耗时相加？如果人工审阅是瓶颈，执行阶段的重叠能节省多少交付时间？准备定义一致的两组计时和样本结果。 [真实模型脚本](../scripts/test-real-concurrency.ps1)

#### 三道简历追问示范

**追问 3：投递成功以后，谁决定 Run 501 归哪个 Worker？**

> 「分发先查到 READY Run，然后把 501 和所需的参数交给 Worker。真正领取时，Worker 还要更新 Run 501 这一行。SQL 条件要求它仍是 READY，并且版本和预期 token 都对得上。假如 A 先更新成功，B 再更新就影响 0 行，只有 A 进入执行过程。我可以分别指出分发入口和决定归属的 SQL。」

面试官再问「两个数据库为什么还会一起挂」时，先区分两条连接配置与两套独立实例。两个 Schema 如果同在一个实例，实例停机后两边都无法正常访问。白板上可把同一个 MySQL 外框画出来。 [分发执行器](../agentflow/agentflow-worker/src/main/java/cn/agentflow/worker/executor/CodingDispatchJobExecutor.java) · [执行 Mapper](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/mapper/AfRunMapper.java)

**追问 8：每分钟允许启动两个 Run，我开两个 Run，每个发十次模型请求，会发生什么？**

> 「举例假设窗口配额为 2，两个新 Run 都通过了调度检查，它们各占一个启动名额。每个 Run 内部如果再向供应商发十次请求，供应商可能收到二十次。要回答供应商限额是否超出，需要从请求侧计数。项目内还会读取 CLI 推送的用量，按预算判断是否中断，最后记录结算能观察到的数据。」

面试官再追问「每项都剩 1000 Token，两项同时跑能否合计用到 2000」时，把“读取余额”和“预占余额”画成两个动作。当前途中检查主要依赖已结算用量与本次流式用量。如果两次读取之间都没有新的结算，二者可能看到同一份余额。这种场景可以用两个执行并行的测试单独覆盖。 [限流实现](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/RedisRateLimiter.java) · [执行编排器](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/sandbox/CodingRunOrchestrator.java)

**追问 9：合并已经成功，进程关掉时数据库还写着 `MERGING`，怎么处理？**

> 「数据库先留下一条合并意图。重启后，对账任务读取超时的 `MERGING` 记录，再查任务分支是否已被目标分支纳入。Git 检查返回 0 时，对账可以补写审批状态、任务状态，并为周期任务计算下一期。到期的下游任务可在后续扫描时根据前序状态重新判断。Git 检查返回非零时，当前代码把 Run 退回待审批状态。」

面试官可能跟问两个边界。分支确实未合入、Git 读取失败都可能返回非零，当前布尔值检查把二者走进同一个分支。另一种情况是合入时 `main` 在 `M1`，对账时已推进到 `M2`，审批日志可能记下当时读到的 `M2`。要证明准确的合并提交，需有对应的提交证据。 [审批服务](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ApprovalService.java) · [对账服务](../agentflow/agentflow-core/src/main/java/cn/agentflow/core/service/ReconciliationService.java)

### 8.6 基础口试与答案

每道题先合上文档，用自己的话答两个句子。答完再读解析，逐个定位里面出现的数据或动作。

1. **我点「创建任务」，为什么页面很快返回，而 Agent 还没启动？**

   创建接口只校验并保存 Task，例如 `#101`。到期或手动触发以后，才检查它能否生成 `#501` 并派发给 Worker。浏览器收到 HTTP 成功响应可以展示任务卡。执行状态要继续查询或接收事件。追问「Redis 唤醒送到了吗」时，可以先以数据库的 Task 和 Run 状态定位链路走到哪一步。

2. **为什么需要 Task、Run 和 attempt 三个概念？**

   Task 描述要做什么，Run 记录一次业务执行，attempt 记录该 Run 被领取多少次。Run 501 被打回时会新建 Run 502，保留审批历史和原任务卡。Run 501 的 Worker 失联后重新领取时，可以沿用 501 并增加 attempt 和代际 token。先问触发了哪一种流程，再判断 ID 是否会变化。

3. **王同学和李同学同时编辑同一张卡，为什么后提交的人收到 409？**

   两人开始编辑时都看到 `version=3`。先保存的人用条件 `id=101 AND version=3` 成功修改一行，并把版本推进到 4。后保存的人还提交版本 3，条件匹配 0 行。服务返回 409，让用户先看最新内容。若两人分别改不同任务，两个版本都可能有效。依赖图的无环性需要额外协调。

4. **项目已经有行锁，为什么还需要 `READ_COMMITTED`？**

   项目行锁让两个同项目编辑事务按顺序过关。若第二个事务拿锁前就做了 RR 的普通查询，拿到锁之后仍可能沿用那个旧快照。当前逻辑在项目锁后重新读取，`READ_COMMITTED` 下读取新的已提交视图，再交给 Kahn 算法检查。可以用两次分别加反向依赖的事务复述这个故障。

5. **两个 Worker 同时看见 READY，为什么发给两个也能正确领取？**

   看见 READY 只是读取了候选。两者随后向数据库提交带状态、版本和预期 token 的更新。一个成功后，另一个的条件就不再成立。拿到执行权的 Worker 才能启动自己的执行。本地 Java 锁只协调所在进程内的线程，数据库条件更新可以协调访问同一行的不同进程。

6. **101 已经生成 Diff，为什么 102 还要等？**

   Diff 说明任务分支上有什么修改。102 依赖的是前置任务通过审批后的状态，而 101 此时还在 `WAITING_APPROVAL`。只有完成合入并将状态推进到 `SUCCEEDED`，已到期的 102 才具备激活条件。这样 102 可以以包含已验收前序变更的主分支为基准。

7. **Docker 限制容器内存，为什么还要 Git Worktree？**

   Docker 管进程环境和资源限制。Worktree 管工作文件和任务分支，让不同 Run 有不同目录可写。它们一起使用时，容器挂载当前 Worktree，写入可保留到宿主目录。未持久化的会话历史、远程模型计费和主分支审批各自有另外的约束。

8. **有人说「有消息 ID，就可以证明 SSE 没丢」，怎么检查这句话？**

   先查事件是否已入库，再查浏览器连的是哪个项目、它的 `Last-Event-ID` 是什么。回放能按 ID 恢复一部分已提交记录并抑制重复。单向广播丢失、游标已经越过一条晚提交记录、以及超过回放上限，分别需要单独验证。项目之间共用事件表也会产生自然的 ID 间隔。

9. **我们证明了多少并发，成功到什么阶段？**

   历史 Mock 一轮是 100 个提交任务、40 个配置槽位、39 条 `RUNNING` 采样峰值，结果截止到 `WAITING_APPROVAL`。真实模型另有小样本。`113 ÷ 48` 比较的是并发运行中任务耗时之和与墙钟，若要宣称有串行对照的实测加速比，需要按同样输入和验收口径补做串行实验。
