package cn.agentflow.core.service;

import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.mapper.AfApprovalLogMapper;
import cn.agentflow.core.mapper.AfProjectMapper;
import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.mapper.AfScheduleTaskMapper;
import cn.agentflow.core.sandbox.AgentExecutionEngine;
import cn.agentflow.core.sandbox.GitWorktreeManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReconciliationAndApprovalSafetyTest {

    private AfScheduleTaskMapper taskMapper;
    private AfRunMapper runMapper;
    private AfProjectMapper projectMapper;
    private AfApprovalLogMapper approvalLogMapper;
    private AgentExecutionEngine executionEngine;
    private GitWorktreeManager worktreeManager;
    private RedisRateLimiter rateLimiter;
    private EventPublisherService eventPublisher;
    private ReconciliationService reconciliationService;
    private ApprovalService approvalService;
    private ScheduleTaskService scheduleTaskService;

    @BeforeEach
    void setUp() {
        taskMapper = mock(AfScheduleTaskMapper.class);
        runMapper = mock(AfRunMapper.class);
        projectMapper = mock(AfProjectMapper.class);
        approvalLogMapper = mock(AfApprovalLogMapper.class);
        executionEngine = mock(AgentExecutionEngine.class);
        worktreeManager = mock(GitWorktreeManager.class);
        rateLimiter = mock(RedisRateLimiter.class);
        eventPublisher = mock(EventPublisherService.class);
        ObjectMapper om = new ObjectMapper();
        DagValidator dagValidator = new DagValidator(om);
        AgentFlowProperties props = new AgentFlowProperties();
        AgentFlowMetrics metrics = mock(AgentFlowMetrics.class);

        TransactionTemplate transactions = mock(TransactionTemplate.class);
        doAnswer(call -> ((TransactionCallback<?>) call.getArgument(0))
            .doInTransaction(new SimpleTransactionStatus())).when(transactions).execute(any());
        reconciliationService = new ReconciliationService(
            taskMapper, runMapper, projectMapper, approvalLogMapper, dagValidator,
            executionEngine, worktreeManager, rateLimiter, eventPublisher, props, metrics, transactions
        );
        approvalService = new ApprovalService(
            runMapper, taskMapper, projectMapper, approvalLogMapper,
            worktreeManager, executionEngine, reconciliationService, eventPublisher,
            mock(TransactionTemplate.class), om
        );
        scheduleTaskService = new ScheduleTaskService(
            projectMapper, taskMapper, runMapper, dagValidator, reconciliationService, eventPublisher
        );
    }

    @Test
    void reclaimExpiredLeaseDoesNotKillContainerOrReleaseSlotWhenCasFails() {
        AfRun expired = AfRun.builder()
            .id(42L).taskId(420L).projectId(1L).status("RUNNING")
            .leaseToken(2L).attemptNo(1).maxAttempts(3).containerId("agentflow-run-42-t2").build();
        when(runMapper.findExpiredRunningRuns(50)).thenReturn(List.of(expired));
        // Simulate Worker successfully renewing lease milliseconds before controller CAS
        when(runMapper.reclaimExpiredLeaseWithBackoff(42L, 2L, 2)).thenReturn(0);

        int reclaimed = reconciliationService.reclaimExpiredLeases(50);

        assertEquals(0, reclaimed);
        verify(executionEngine, never()).reclaimOrphanContainers(anyLong(), any());
        verify(executionEngine, never()).killContainer(any());
        verify(rateLimiter, never()).releaseConcurrencySlot(anyLong(), anyLong(), anyLong());
    }

    @Test
    void reclaimExpiredLeaseCleansOnlyExactExpiredGenerationAfterCasWins() {
        AfRun expired = AfRun.builder()
            .id(43L).taskId(430L).projectId(1L).status("RUNNING")
            .leaseToken(3L).attemptNo(1).maxAttempts(3).containerId("agentflow-run-43-t3").build();
        when(runMapper.findExpiredRunningRuns(50)).thenReturn(List.of(expired));
        when(runMapper.reclaimExpiredLeaseWithBackoff(43L, 3L, 2)).thenReturn(1);
        when(executionEngine.reclaimOrphanContainers(43L, 3L)).thenReturn(1);

        int reclaimed = reconciliationService.reclaimExpiredLeases(50);

        assertEquals(1, reclaimed);
        verify(executionEngine).reclaimOrphanContainers(43L, 3L);
        verify(executionEngine).killContainer("agentflow-run-43-t3");
        verify(rateLimiter).releaseConcurrencySlot(1L, 43L, 3L);
        verify(taskMapper).updateStatusIfCurrentRun(430L, 43L, "QUEUED");
    }

    @Test
    void cancelAlreadySucceededRunThrowsWithoutMutatingTaskOrBroadcastingKill() {
        AfRun succeeded = AfRun.builder().id(88L).taskId(880L).projectId(1L).status("SUCCEEDED").build();
        when(runMapper.findById(88L)).thenReturn(succeeded);
        when(runMapper.cancelRun(88L)).thenReturn(0);

        assertThrows(IllegalStateException.class, () -> approvalService.cancelRun(88L));
        verify(taskMapper, never()).updateStatus(anyLong(), anyString());
        verify(taskMapper, never()).updateStatusIfCurrentRun(anyLong(), anyLong(), anyString());
        verify(eventPublisher, never()).publishKillSignal(anyLong(), any());
    }

    @Test
    void triggerNowRejectsDuplicateActiveRunUnderProjectRowLock() {
        AfScheduleTask task = AfScheduleTask.builder().id(90L).projectId(5L).status("QUEUED").build();
        when(taskMapper.findProjectId(90L)).thenReturn(5L);
        when(taskMapper.findById(90L)).thenReturn(task);
        when(projectMapper.lockByIdForUpdate(5L)).thenReturn(AfProject.builder().id(5L).build());
        when(runMapper.countActiveRunsByTaskId(90L)).thenReturn(1);

        assertThrows(IllegalStateException.class, () -> scheduleTaskService.triggerNow(90L));
        verify(projectMapper).lockByIdForUpdate(5L);
        verify(runMapper, never()).insertIgnore(any());
    }

    @Test
    void reconcileStuckMergingRunsHandlesBothAlreadyMergedAndUnmergedCrashStates() {
        AfRun mergedRun = AfRun.builder()
            .id(101L).taskId(1001L).projectId(1L).status("MERGING")
            .branchName("agent/task-1001-run-101").reviewerId(1L).build();
        AfRun unmergedRun = AfRun.builder()
            .id(102L).taskId(1002L).projectId(1L).status("MERGING")
            .branchName("agent/task-1002-run-102").reviewerId(1L).build();
        AfProject project = AfProject.builder().id(1L).repoPath("D:/tmp/repo").defaultBranch("main").build();

        when(runMapper.findStuckMergingRuns(90, 50)).thenReturn(List.of(mergedRun, unmergedRun));
        when(projectMapper.findById(1L)).thenReturn(project);
        when(worktreeManager.isBranchMergedInto(Path.of("D:/tmp/repo"), "main", "agent/task-1001-run-101")).thenReturn(true);
        when(worktreeManager.isBranchMergedInto(Path.of("D:/tmp/repo"), "main", "agent/task-1002-run-102")).thenReturn(false);
        when(worktreeManager.resolveBranchHeadSha(Path.of("D:/tmp/repo"), "main")).thenReturn("abcdef1234567");
        when(runMapper.casUpdateApprovalState(eq(101L), eq("MERGING"), eq("SUCCEEDED"), any(), any())).thenReturn(1);
        when(runMapper.casUpdateApprovalState(eq(102L), eq("MERGING"), eq("WAITING_APPROVAL"), any(), any())).thenReturn(1);

        int recovered = reconciliationService.reconcileStuckMergingRuns(50);

        assertEquals(2, recovered);
        verify(taskMapper).updateStatusIfCurrentRun(1001L, 101L, "SUCCEEDED");
        verify(approvalLogMapper).insert(any());
        verify(runMapper).casUpdateApprovalState(eq(102L), eq("MERGING"), eq("WAITING_APPROVAL"), any(), any());
    }
}
