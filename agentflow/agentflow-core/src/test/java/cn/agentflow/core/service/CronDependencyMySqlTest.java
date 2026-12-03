package cn.agentflow.core.service;

import cn.agentflow.api.dto.ApprovalRequest;
import cn.agentflow.core.config.AgentFlowCoreConfig;
import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.mapper.AfApprovalLogMapper;
import cn.agentflow.core.mapper.AfProjectMapper;
import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.mapper.AfScheduleTaskMapper;
import cn.agentflow.core.sandbox.AgentExecutionEngine;
import cn.agentflow.core.sandbox.GitWorktreeManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "AGENTFLOW_TEST_MYSQL_URL",
    matches = "jdbc:mysql://127\\.0\\.0\\.1:\\d+/agentflow_business_test")
class CronDependencyMySqlTest {

    private static final Path REPO = Path.of("test-only");
    private static final String BRANCH = "agent/cron-dependency";
    private final GitWorktreeManager worktrees = mock(GitWorktreeManager.class);
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private AfScheduleTaskMapper tasks;
    private AfRunMapper runs;
    private ScheduleTaskService schedules;
    private ApprovalService approvals;
    private ReconciliationService reconciliation;
    private Long projectId;

    @BeforeEach
    void setUp() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("AGENTFLOW_TEST_MYSQL_URL"), "root", "");
        jdbc = new JdbcTemplate(dataSource);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var factory = new AgentFlowCoreConfig().agentFlowSqlSessionFactory(dataSource);
        factory.getConfiguration().addMapper(AfScheduleTaskMapper.class);
        factory.getConfiguration().addMapper(AfRunMapper.class);
        factory.getConfiguration().addMapper(AfProjectMapper.class);
        factory.getConfiguration().addMapper(AfApprovalLogMapper.class);
        var session = new SqlSessionTemplate(factory);
        tasks = session.getMapper(AfScheduleTaskMapper.class);
        runs = session.getMapper(AfRunMapper.class);
        var projects = session.getMapper(AfProjectMapper.class);
        var approvalLogs = session.getMapper(AfApprovalLogMapper.class);
        var json = new ObjectMapper();
        var dag = new DagValidator(json);
        var engine = mock(AgentExecutionEngine.class);
        var events = mock(EventPublisherService.class);
        reconciliation = new ReconciliationService(tasks, runs, projects, approvalLogs, dag, engine, worktrees,
            mock(RedisRateLimiter.class), events, new AgentFlowProperties(), mock(AgentFlowMetrics.class), transactions);
        approvals = new ApprovalService(runs, tasks, projects, approvalLogs, worktrees, engine, reconciliation,
            events, transactions, json);
        schedules = new ScheduleTaskService(projects, tasks, runs, dag, reconciliation, events);

        String name = "cron-dependency-" + UUID.randomUUID();
        jdbc.update("INSERT INTO af_project(name, repo_path) VALUES (?, ?)", name, REPO.toString());
        projectId = jdbc.queryForObject("SELECT id FROM af_project WHERE name = ?", Long.class, name);
    }

    @AfterEach
    void cleanUp() {
        if (projectId == null) {
            return;
        }
        jdbc.update("DELETE l FROM af_approval_log l JOIN af_run r ON r.id = l.run_id WHERE r.project_id = ?", projectId);
        jdbc.update("DELETE FROM af_run WHERE project_id = ?", projectId);
        jdbc.update("DELETE FROM af_schedule_task WHERE project_id = ?", projectId);
        jdbc.update("DELETE FROM af_project WHERE id = ?", projectId);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void approvedRecurringRunUnblocksDueDownstreamAfterReschedule(boolean recoverMerge) {
        LocalDateTime due = LocalDateTime.now().minusHours(1);
        long upstream = insertTask("upstream", "CRON", "WAITING_APPROVAL", due, List.of());
        long downstream = insertTask("downstream", "ONCE", "SCHEDULED", due.plusMinutes(15), List.of(upstream));
        long runId = insertCurrentRun(upstream, recoverMerge ? "MERGING" : "WAITING_APPROVAL");
        assertThat(reconciliation.activateDueTasks(10)).isZero();
        assertThat(tasks.findById(downstream).getStatus()).isEqualTo("PENDING_DEPS");

        if (recoverMerge) {
            when(worktrees.isBranchMergedInto(REPO, "main", BRANCH)).thenReturn(true);
            when(worktrees.resolveBranchHeadSha(REPO, "main")).thenReturn("recovered-sha");
            assertThat(reconciliation.reconcileStuckMergingRuns(10)).isEqualTo(1);
            assertThat(reconciliation.activateDueTasks(10)).isEqualTo(1);
        } else {
            when(worktrees.mergeBranch(eq(REPO), eq("main"), eq(BRANCH), anyString())).thenReturn("merge-sha");
            var request = new ApprovalRequest();
            request.setReviewerId(1L);
            assertThat(approvals.approveAndMerge(runId, request)).containsEntry("unlockedDownstreamTasks", 1);
        }

        assertThat(runs.findById(runId).getStatus()).isEqualTo("SUCCEEDED");
        assertThat(tasks.findById(upstream).getStatus()).isEqualTo("SCHEDULED");
        assertThat(runs.findByTaskId(downstream)).singleElement().satisfies(run ->
            assertThat(run.getStatus()).isEqualTo("READY"));
        assertThat(reconciliation.activateDueTasks(10)).isZero();
        assertThat(runs.findByTaskId(downstream)).hasSize(1);
    }

    @Test
    void manualLaunchRequiresAllDependenciesAndRejectsSuccessFromBeforeTheNextDueOccurrence() {
        LocalDateTime tomorrow = LocalDateTime.now().plusDays(1);
        long recurring = insertTask("recurring", "CRON", "SCHEDULED", tomorrow, List.of());
        long once = insertTask("once", "ONCE", "SCHEDULED", tomorrow, List.of());
        long downstream = insertTask("downstream", "ONCE", "SCHEDULED", tomorrow, List.of(recurring, once));
        insertCurrentRun(recurring, "SUCCEEDED");

        assertThatThrownBy(() -> transactions.execute(ignored -> schedules.triggerNow(downstream)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("前置依赖");
        jdbc.update("UPDATE af_schedule_task SET status = 'SUCCEEDED' WHERE id = ?", once);
        assertThat(transactions.execute(ignored -> schedules.triggerNow(downstream)).getStatus()).isEqualTo("READY");

        long nextDownstream = insertTask("next-downstream", "ONCE", "SCHEDULED", tomorrow, List.of(recurring, once));
        jdbc.update("UPDATE af_schedule_task SET scheduled_at = NOW() WHERE id = ?", recurring);
        assertThatThrownBy(() -> transactions.execute(ignored -> schedules.triggerNow(nextDownstream)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("前置依赖");
        assertThat(runs.findByTaskId(nextDownstream)).isEmpty();
    }

    private long insertTask(String title, String type, String status, LocalDateTime scheduledAt, List<Long> deps) {
        jdbc.update("""
            INSERT INTO af_schedule_task
                (project_id, creator_id, title, prompt, schedule_type, cron_expr, scheduled_at, end_at, status, depends_on_json)
            VALUES (?, 1, ?, 'test', ?, ?, ?, ?, ?, ?)
            """, projectId, title, type, "CRON".equals(type) ? "0 0 0 1 1 *" : null,
            scheduledAt, scheduledAt.plusMinutes(30), status, deps.toString());
        return jdbc.queryForObject("SELECT id FROM af_schedule_task WHERE project_id = ? AND title = ?",
            Long.class, projectId, title);
    }

    private long insertCurrentRun(long taskId, String status) {
        String key = "test-" + UUID.randomUUID();
        jdbc.update("""
            INSERT INTO af_run (task_id, project_id, idempotency_key, status, branch_name, reviewer_id, updated_at)
            VALUES (?, ?, ?, ?, ?, 1, DATE_SUB(NOW(), INTERVAL 2 MINUTE))
            """, taskId, projectId, key, status, BRANCH);
        Long runId = runs.findByIdempotencyKey(key).getId();
        jdbc.update("UPDATE af_schedule_task SET current_run_id = ? WHERE id = ?", runId, taskId);
        return runId;
    }
}
