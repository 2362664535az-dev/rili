package cn.agentflow.core.service;

import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.mapper.*;
import cn.agentflow.core.sandbox.AgentExecutionEngine;
import cn.agentflow.core.sandbox.GitWorktreeManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReconciliationCronRecoveryTest {

    @Test
    void recoveredCronMergeAdvancesTheNextOccurrenceWithinTheFinalizationTransaction() {
        Fixture fixture = new Fixture("CRON", 42L);
        LocalDateTime before = LocalDateTime.now();

        assertEquals(1, fixture.service.reconcileStuckMergingRuns(10));

        assertEquals("SCHEDULED", fixture.task.getStatus(), "a recovered periodic task must run again");
        assertTrue(fixture.task.getScheduledAt().isAfter(before));
        assertEquals(Duration.ofMinutes(30), Duration.between(fixture.task.getScheduledAt(), fixture.task.getEndAt()));
        assertEquals(1, fixture.reschedules);
        verify(fixture.transactionManager).commit(any(TransactionStatus.class));
        verify(fixture.approvalLogMapper).insert(any());
    }

    @Test
    void recoveringHistoricalCronRunDoesNotOverwriteTheNewCurrentRunSchedule() {
        Fixture fixture = new Fixture("CRON", 99L);
        fixture.task.setStatus("RUNNING");
        LocalDateTime scheduledAt = fixture.task.getScheduledAt();

        assertEquals(1, fixture.service.reconcileStuckMergingRuns(10));

        assertEquals("RUNNING", fixture.task.getStatus());
        assertEquals(scheduledAt, fixture.task.getScheduledAt());
        assertEquals(0, fixture.reschedules);
    }

    @Test
    void recoveredOneTimeMergeFinishesWithoutCreatingAnotherOccurrence() {
        Fixture fixture = new Fixture("ONCE", 42L);
        LocalDateTime scheduledAt = fixture.task.getScheduledAt();

        assertEquals(1, fixture.service.reconcileStuckMergingRuns(10));

        assertEquals("SUCCEEDED", fixture.task.getStatus());
        assertEquals(scheduledAt, fixture.task.getScheduledAt());
        assertEquals(0, fixture.reschedules);
    }

    private static class Fixture {
        final AfScheduleTask task;
        final AfApprovalLogMapper approvalLogMapper = mock(AfApprovalLogMapper.class);
        final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        final TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        final ReconciliationService service;
        int reschedules;

        Fixture(String scheduleType, Long currentRunId) {
            LocalDateTime scheduledAt = LocalDateTime.now().minusDays(1);
            task = AfScheduleTask.builder().id(7L).projectId(1L).status("WAITING_APPROVAL")
                .scheduleType(scheduleType).cronExpr("0 */5 * * * *").currentRunId(currentRunId)
                .scheduledAt(scheduledAt).endAt(scheduledAt.plusMinutes(30)).build();
            AfRun run = AfRun.builder().id(42L).taskId(7L).projectId(1L).status("MERGING")
                .branchName("agent/task-7-run-42").reviewerId(1L).build();
            AfRunMapper runMapper = mock(AfRunMapper.class);
            when(runMapper.findStuckMergingRuns(90, 10)).thenReturn(List.of(run));
            when(runMapper.casUpdateApprovalState(eq(42L), eq("MERGING"), eq("SUCCEEDED"), any(), any())).thenReturn(1);
            AfScheduleTaskMapper taskMapper = mock(AfScheduleTaskMapper.class, call -> {
                switch (call.getMethod().getName()) {
                    case "findById":
                        return task;
                    case "updateStatusIfCurrentRun":
                        if (!task.getCurrentRunId().equals(call.getArgument(1))) return 0;
                        task.setStatus(call.getArgument(2));
                        return 1;
                    case "rescheduleCronTaskIfCurrentRun":
                        if (!task.getCurrentRunId().equals(call.getArgument(1))) return 0;
                        task.setScheduledAt(call.getArgument(2));
                        task.setEndAt(call.getArgument(3));
                        task.setStatus("SCHEDULED");
                        reschedules++;
                        return 1;
                    default:
                        return Answers.RETURNS_DEFAULTS.answer(call);
                }
            });
            AfProjectMapper projectMapper = mock(AfProjectMapper.class);
            when(projectMapper.findById(1L)).thenReturn(AfProject.builder()
                .id(1L).repoPath("D:/tmp/repo").defaultBranch("main").build());
            GitWorktreeManager worktreeManager = mock(GitWorktreeManager.class);
            when(worktreeManager.isBranchMergedInto(Path.of("D:/tmp/repo"), "main", run.getBranchName())).thenReturn(true);
            when(worktreeManager.resolveBranchHeadSha(Path.of("D:/tmp/repo"), "main")).thenReturn("abcdef1234567");
            when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            service = new ReconciliationService(taskMapper, runMapper, projectMapper, approvalLogMapper,
                new DagValidator(new ObjectMapper()), mock(AgentExecutionEngine.class), worktreeManager,
                mock(RedisRateLimiter.class), mock(EventPublisherService.class),
                new AgentFlowProperties(), mock(AgentFlowMetrics.class), transactionTemplate);
        }
    }
}
