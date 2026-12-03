SET NAMES utf8mb4;

-- ----------------------------
-- 1. CREATE AGENTFLOW DATABASE & PRIVILEGES
-- ----------------------------
CREATE DATABASE IF NOT EXISTS agentflow DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON agentflow.* TO 'disjob'@'%';
GRANT ALL PRIVILEGES ON agentflow.* TO 'disjob'@'localhost';
FLUSH PRIVILEGES;

USE agentflow;

-- ----------------------------
-- 2. AGENTFLOW BUSINESS TABLES (7 Core Tables)
-- ----------------------------

CREATE TABLE IF NOT EXISTS `af_project` (
  `id`                  BIGINT        UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '项目ID',
  `name`                VARCHAR(100)           NOT NULL                COMMENT '项目名称',
  `description`         VARCHAR(500)           DEFAULT NULL            COMMENT '项目简介',
  `repo_path`           VARCHAR(500)           NOT NULL                COMMENT '本地Git仓库绝对路径',
  `default_branch`      VARCHAR(100)           NOT NULL DEFAULT 'main' COMMENT '目标主分支',
  `sandbox_image`       VARCHAR(200)           NOT NULL DEFAULT 'agentflow-sandbox:latest' COMMENT 'Docker沙箱镜像',
  `max_concurrent_runs` INT           UNSIGNED NOT NULL DEFAULT 3      COMMENT '最大并发执行Agent数',
  `daily_token_limit`   BIGINT        UNSIGNED NOT NULL DEFAULT 2000000 COMMENT '每日Token预算上限',
  `created_at`          DATETIME               NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`          DATETIME               NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_project_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='实验室项目与Git仓库配置';

CREATE TABLE IF NOT EXISTS `af_member` (
  `id`            BIGINT       UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '成员ID',
  `username`      VARCHAR(64)           NOT NULL                COMMENT '登录用户名',
  `password_hash` VARCHAR(128)          NOT NULL                COMMENT 'SHA-256 加盐密码哈希',
  `display_name`  VARCHAR(64)           NOT NULL                COMMENT '展示昵称',
  `role`          VARCHAR(20)           NOT NULL DEFAULT 'MEMBER' COMMENT '角色: ADMIN/MEMBER',
  `avatar_color`  VARCHAR(20)           NOT NULL DEFAULT '#3B82F6' COMMENT '头像主题色',
  `created_at`    DATETIME              NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_member_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='实验室协作成员与RBAC角色';

CREATE TABLE IF NOT EXISTS `af_schedule_task` (
  `id`                BIGINT        UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '排期任务ID',
  `project_id`        BIGINT        UNSIGNED NOT NULL                COMMENT '所属项目ID',
  `creator_id`        BIGINT        UNSIGNED NOT NULL                COMMENT '创建成员ID',
  `title`             VARCHAR(200)           NOT NULL                COMMENT '任务标题',
  `prompt`            TEXT                   NOT NULL                COMMENT '交给Coding Agent的任务需求说明',
  `schedule_type`     VARCHAR(16)            NOT NULL DEFAULT 'ONCE' COMMENT '排期模式: ONCE(单次)/CRON(周期定时)',
  `cron_expr`         VARCHAR(64)            DEFAULT NULL            COMMENT 'Spring 6位Cron表达式(当schedule_type=CRON时生效)',
  `scheduled_at`      DATETIME               NOT NULL                COMMENT '预约开始时间(或下次触发时间)',
  `end_at`            DATETIME               NOT NULL                COMMENT '预约结束时间(课程表展示时长)',
  `depends_on_json`   JSON                   DEFAULT NULL            COMMENT '前置依赖任务ID列表, 如 [1,2]',
  `status`            VARCHAR(32)            NOT NULL DEFAULT 'SCHEDULED' COMMENT 'SCHEDULED/PENDING_DEPS/QUEUED/RUNNING/WAITING_APPROVAL/SUCCEEDED/FAILED/CANCELLED',
  `current_run_id`    BIGINT        UNSIGNED DEFAULT NULL            COMMENT '当前关联执行RunID',
  `max_budget_tokens` BIGINT        UNSIGNED NOT NULL DEFAULT 200000 COMMENT '单任务Token预算熔断上限',
  `version`           INT           UNSIGNED NOT NULL DEFAULT 0      COMMENT '乐观锁版本号(防多人并发编辑覆盖)',
  `created_at`        DATETIME               NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`        DATETIME               NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_project_schedule` (`project_id`, `scheduled_at`),
  KEY `idx_status_schedule` (`status`, `scheduled_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='团队共享排期日历任务';

CREATE TABLE IF NOT EXISTS `af_run` (
  `id`                BIGINT        UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '执行实例ID',
  `task_id`           BIGINT        UNSIGNED NOT NULL                COMMENT '关联排期任务ID',
  `project_id`        BIGINT        UNSIGNED NOT NULL                COMMENT '所属项目ID',
  `idempotency_key`   VARCHAR(128)           NOT NULL                COMMENT '幂等键(防重复创建Run)',
  `attempt_no`        INT           UNSIGNED NOT NULL DEFAULT 0      COMMENT '当前已执行尝试次数',
  `max_attempts`      INT           UNSIGNED NOT NULL DEFAULT 3      COMMENT '最大重试次数(毒丸任务防雪崩)',
  `next_retry_at`     DATETIME               DEFAULT NULL            COMMENT '指数退避下次允许调度时间',
  `status`            VARCHAR(32)            NOT NULL DEFAULT 'READY' COMMENT 'READY/RUNNING/WAITING_APPROVAL/MERGING/SUCCEEDED/CHANGES_REQUESTED/FAILED/CANCELLED',
  `branch_name`       VARCHAR(160)           DEFAULT NULL            COMMENT '独立Git分支名',
  `worktree_path`     VARCHAR(500)           DEFAULT NULL            COMMENT '独立Git Worktree路径',
  `container_id`      VARCHAR(128)           DEFAULT NULL            COMMENT '当前运行Docker容器ID',
  `claude_session_id` VARCHAR(128)           DEFAULT NULL            COMMENT 'Claude Code会话ID(支持--resume续改)',
  `diff_summary_json` JSON                   DEFAULT NULL            COMMENT '变更文件统计摘要',
  `diff_content`      LONGTEXT               DEFAULT NULL            COMMENT 'Git Diff全文(供前端审查)',
  `summary_output`    TEXT                   DEFAULT NULL            COMMENT 'Agent最终汇报摘要或错误原因',
  `review_comment`    TEXT                   DEFAULT NULL            COMMENT '人工打回评审意见',
  `reviewer_id`       BIGINT        UNSIGNED DEFAULT NULL            COMMENT '审批成员ID',
  `lease_token`       BIGINT        UNSIGNED NOT NULL DEFAULT 0      COMMENT 'Fencing Token(防假死Worker脑裂覆盖)',
  `lease_owner`       VARCHAR(128)           DEFAULT NULL            COMMENT '持有租约的Worker标识',
  `lease_until`       DATETIME               DEFAULT NULL            COMMENT '租约过期时间',
  `version`           INT           UNSIGNED NOT NULL DEFAULT 0      COMMENT '乐观锁版本号',
  `started_at`        DATETIME               DEFAULT NULL,
  `finished_at`       DATETIME               DEFAULT NULL,
  `created_at`        DATETIME               NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`        DATETIME               NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_run_idempotency` (`idempotency_key`),
  KEY `idx_run_status_retry` (`status`, `next_retry_at`),
  KEY `idx_run_status_lease` (`status`, `lease_until`),
  KEY `idx_run_task` (`task_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent单次执行实例与分布式租约状态';

CREATE TABLE IF NOT EXISTS `af_agent_event` (
  `id`           BIGINT      UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '全局事件ID(兼作SSE Last-Event-ID)',
  `project_id`   BIGINT      UNSIGNED NOT NULL                COMMENT '所属项目ID',
  `task_id`      BIGINT      UNSIGNED NOT NULL                COMMENT '关联任务ID',
  `run_id`       BIGINT      UNSIGNED DEFAULT NULL            COMMENT '关联执行RunID',
  `seq`          INT         UNSIGNED NOT NULL DEFAULT 0      COMMENT 'Run内顺序号',
  `event_type`   VARCHAR(32)          NOT NULL                COMMENT 'TASK_UPDATED/SYSTEM/THINKING/TOOL_USE/TOOL_RESULT/DIFF_READY/STATUS/ERROR',
  `payload_json` JSON                 NOT NULL                COMMENT '结构化事件内容',
  `created_at`   DATETIME             NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_event_project_id` (`project_id`, `id`),
  KEY `idx_event_run_seq` (`run_id`, `seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent结构化轨迹与实时协作事件流';

CREATE TABLE IF NOT EXISTS `af_usage` (
  `id`            BIGINT        UNSIGNED NOT NULL AUTO_INCREMENT,
  `request_id`    VARCHAR(128)           NOT NULL                COMMENT '幂等请求ID',
  `project_id`    BIGINT        UNSIGNED NOT NULL,
  `task_id`       BIGINT        UNSIGNED NOT NULL,
  `run_id`        BIGINT        UNSIGNED NOT NULL,
  `model`         VARCHAR(100)           NOT NULL DEFAULT 'deepseek-chat',
  `input_tokens`  BIGINT        UNSIGNED NOT NULL DEFAULT 0,
  `output_tokens` BIGINT        UNSIGNED NOT NULL DEFAULT 0,
  `cost_usd`      DECIMAL(12,6)          NOT NULL DEFAULT 0.000000,
  `created_at`    DATETIME               NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_usage_request` (`request_id`),
  KEY `idx_usage_project_time` (`project_id`, `created_at`),
  KEY `idx_usage_run` (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型Token消耗与成本账本';

CREATE TABLE IF NOT EXISTS `af_approval_log` (
  `id`               BIGINT       UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_id`          BIGINT       UNSIGNED NOT NULL,
  `run_id`           BIGINT       UNSIGNED NOT NULL,
  `reviewer_id`      BIGINT       UNSIGNED NOT NULL,
  `decision`         VARCHAR(20)           NOT NULL COMMENT 'APPROVED/REJECTED',
  `comment`          TEXT                  DEFAULT NULL,
  `merge_commit_sha` VARCHAR(64)           DEFAULT NULL,
  `created_at`       DATETIME              NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_approval_run` (`run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='人工代码审查审批审计记录';

-- ----------------------------
-- 3. SEED LAB MEMBERS (Default demo password: 123456)
-- SHA-256("agentflow:123456") = 567027c185d9b53cb66a10026434ffd46f6e4b3644bd6313479e164c226d175b
-- ----------------------------
INSERT IGNORE INTO `af_member` (`id`, `username`, `password_hash`, `display_name`, `role`, `avatar_color`) VALUES
  (1, 'alice', '567027c185d9b53cb66a10026434ffd46f6e4b3644bd6313479e164c226d175b', 'Alice (实验室组长)', 'ADMIN',  '#6366F1'),
  (2, 'bob',   '567027c185d9b53cb66a10026434ffd46f6e4b3644bd6313479e164c226d175b', 'Bob (算法研发)',     'MEMBER', '#10B981'),
  (3, 'carol', '567027c185d9b53cb66a10026434ffd46f6e4b3644bd6313479e164c226d175b', 'Carol (后端工程)',   'MEMBER', '#F59E0B');

-- ----------------------------
-- 4. REGISTER DISJOB WORKER GROUPS & SCHEDULED JOBS
-- ----------------------------
USE disjob;

INSERT IGNORE INTO `sched_group` (`group`, `own_user`, `supervisor_token`, `worker_token`, `user_token`, `dev_users`) VALUES
  ('agentflow-control', 'disjob', 'af-control-sup-token', 'af-control-wrk-token', 'af-control-usr-token', 'admin,alice'),
  ('agentflow-coding',  'disjob', 'af-coding-sup-token',  'af-coding-wrk-token',  'af-coding-usr-token',  'admin,alice');

-- Event-driven immediate dispatch via JobManager.manualTriggerJob() + low-frequency fallback scan (eliminates 3s DB polling waste!)
INSERT INTO `sched_job`
  (`job_id`, `group`, `job_name`, `job_executor`, `job_status`, `job_type`, `route_strategy`, `collision_strategy`, `job_param`, `trigger_type`, `trigger_value`, `next_trigger_time`)
VALUES
  (2001000000000000001, 'agentflow-control', 'agentflow-reconciliation-job',
   'cn.agentflow.worker.executor.ControlReconciliationJobExecutor', 1, 1, 1, 4,
   '{"batchSize":50}', 6, '10', UNIX_TIMESTAMP() * 1000),
  (2001000000000000002, 'agentflow-coding', 'agentflow-coding-dispatch-job',
   'cn.agentflow.worker.executor.CodingDispatchJobExecutor', 1, 1, 1, 1,
   '{"batchSize":50}', 5, '30', UNIX_TIMESTAMP() * 1000)
ON DUPLICATE KEY UPDATE
  `trigger_value` = VALUES(`trigger_value`),
  `job_param` = VALUES(`job_param`),
  `collision_strategy` = VALUES(`collision_strategy`);

-- Disable upstream sample jobs so Supervisor focuses on AgentFlow groups
UPDATE `sched_job` SET `job_status` = 0 WHERE `group` = 'app-test';

COMMIT;
