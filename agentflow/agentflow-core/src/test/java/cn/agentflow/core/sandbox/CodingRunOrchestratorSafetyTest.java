package cn.agentflow.core.sandbox;

import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.entity.AfUsage;
import cn.agentflow.core.mapper.*;
import cn.agentflow.core.service.AgentFlowMetrics;
import cn.agentflow.core.service.EventPublisherService;
import cn.agentflow.core.service.RedisRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CodingRunOrchestratorSafetyTest {

    private AfRunMapper runMapper;
    private AfScheduleTaskMapper taskMapper;
    private AfProjectMapper projectMapper;
    private AfAgentEventMapper eventMapper;
    private AfUsageMapper usageMapper;
    private RedisRateLimiter rateLimiter;
    private GitWorktreeManager worktreeManager;
    private AgentExecutionEngine executionEngine;
    private ClaudeStreamJsonParser parser;
    private EventPublisherService eventPublisher;
    private AgentFlowProperties properties;
    private CodingRunOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        runMapper = mock(AfRunMapper.class);
        taskMapper = mock(AfScheduleTaskMapper.class);
        projectMapper = mock(AfProjectMapper.class);
        eventMapper = mock(AfAgentEventMapper.class);
        usageMapper = mock(AfUsageMapper.class);
        rateLimiter = mock(RedisRateLimiter.class);
        worktreeManager = mock(GitWorktreeManager.class);
        executionEngine = mock(AgentExecutionEngine.class);
        ObjectMapper om = new ObjectMapper();
        parser = new ClaudeStreamJsonParser(om);
        eventPublisher = mock(EventPublisherService.class);
        properties = new AgentFlowProperties();
        AgentFlowMetrics metrics = mock(AgentFlowMetrics.class);
        orchestrator = new CodingRunOrchestrator(
            runMapper, taskMapper, projectMapper, eventMapper, usageMapper,
            rateLimiter, worktreeManager, executionEngine, parser, eventPublisher,
            properties, metrics, om
        );
    }

    @Test
    void deterministicLeaseTokenBindingAndGenerationScopedSlotRelease() {
        AfRun run = AfRun.builder()
            .id(10L).taskId(100L).projectId(1L).status("READY")
            .version(4).leaseToken(2L).attemptNo(2).build();
        AfScheduleTask task = AfScheduleTask.builder()
            .id(100L).projectId(1L).title("T1").prompt("P1").maxBudgetTokens(100000L).build();
        AfProject project = AfProject.builder()
            .id(1L).repoPath("D:/tmp/repo").defaultBranch("main").maxConcurrentRuns(3).dailyTokenLimit(1000000L).build();

        AfRun claimedState = AfRun.builder()
            .id(10L).taskId(100L).projectId(1L).status("RUNNING")
            .version(5).leaseToken(3L).attemptNo(3).build();
        when(runMapper.findById(10L)).thenReturn(run, claimedState);
        when(taskMapper.findById(100L)).thenReturn(task);
        when(projectMapper.findById(1L)).thenReturn(project);
        when(usageMapper.sumTodayTokensByProject(1L)).thenReturn(0L);
        when(rateLimiter.tryAcquireConcurrencySlot(1L, 10L, 3L, 3)).thenReturn(true);
        when(rateLimiter.tryAcquireRpm(1L)).thenReturn(true);
        when(runMapper.claimLeaseCas(10L, 4, 2L, "worker-A", 60)).thenReturn(1);
        when(eventMapper.findMaxSeqByRunId(10L)).thenReturn(0);
        when(worktreeManager.prepareWorktree(any(), eq(100L), eq(10L), any()))
            .thenReturn(GitWorktreeManager.WorktreeInfo.builder().branchName("agent/t100-r10").worktreePath(Path.of("D:/tmp/wt")).build());
        when(executionEngine.resolveMode(any())).thenReturn("MOCK");
        when(executionEngine.execute(any(), any(), any(), any()))
            .thenReturn(AgentExecutionEngine.ExecutionOutcome.builder().modeUsed("MOCK").exitCode(0).cancelled(false).build());
        when(worktreeManager.extractDiff(any(), any(), any()))
            .thenReturn(GitWorktreeManager.DiffResult.builder().diffContent("+ok").files(List.of()).totalAdditions(1).totalDeletions(0).build());
        when(runMapper.completeWithFence(eq(10L), eq(3L), eq("WAITING_APPROVAL"), any(), any(), any())).thenReturn(1);
        when(runMapper.findReadyRunIds(1)).thenReturn(Collections.emptyList());

        boolean ok = orchestrator.executeRun(10L, "worker-A", () -> false);

        assertTrue(ok);
        // Deterministic token=3 (2+1) used everywhere without a second racy findById after claim
        verify(runMapper, times(1)).claimLeaseCas(10L, 4, 2L, "worker-A", 60);
        verify(runMapper, times(1)).completeWithFence(eq(10L), eq(3L), eq("WAITING_APPROVAL"), any(), any(), any());
        verify(taskMapper).updateStatusIfCurrentRun(100L, 10L, "WAITING_APPROVAL");
        verify(rateLimiter).releaseConcurrencySlot(1L, 10L, 3L);
    }

    @Test
    void heartbeatDbOutageTriggersLocalDeadlineSelfKillAndAbortsWriteback() throws Exception {
        properties.getLease().setDurationSeconds(2);
        properties.getLease().setRenewIntervalSeconds(1);

        AfRun run = AfRun.builder()
            .id(20L).taskId(200L).projectId(1L).status("READY")
            .version(0).leaseToken(0L).attemptNo(0).build();
        AfScheduleTask task = AfScheduleTask.builder()
            .id(200L).projectId(1L).title("T2").prompt("P2").maxBudgetTokens(100000L).build();
        AfProject project = AfProject.builder()
            .id(1L).repoPath("D:/tmp/repo").defaultBranch("main").maxConcurrentRuns(3).dailyTokenLimit(1000000L).build();

        when(runMapper.findById(20L)).thenReturn(run);
        when(taskMapper.findById(200L)).thenReturn(task);
        when(projectMapper.findById(1L)).thenReturn(project);
        when(usageMapper.sumTodayTokensByProject(1L)).thenReturn(0L);
        when(rateLimiter.tryAcquireConcurrencySlot(1L, 20L, 1L, 3)).thenReturn(true);
        when(rateLimiter.tryAcquireRpm(1L)).thenReturn(true);
        when(runMapper.claimLeaseCas(20L, 0, 0L, "worker-A", 2)).thenReturn(1);
        when(runMapper.renewLease(20L, 1L, 2)).thenThrow(new RuntimeException("MySQL connection timed out"));
        when(worktreeManager.prepareWorktree(any(), eq(200L), eq(20L), any()))
            .thenReturn(GitWorktreeManager.WorktreeInfo.builder().branchName("agent/t200-r20").worktreePath(Path.of("D:/tmp/wt")).build());
        when(executionEngine.resolveMode(any())).thenReturn("MOCK");

        CountDownLatch stopCalled = new CountDownLatch(1);
        doAnswer(inv -> {
            stopCalled.countDown();
            return null;
        }).when(executionEngine).stopRun(20L);

        when(executionEngine.execute(any(), any(), any(), any())).thenAnswer(inv -> {
            assertTrue(stopCalled.await(5, TimeUnit.SECONDS), "Heartbeat must self-kill when DB outage exceeds lease duration");
            return AgentExecutionEngine.ExecutionOutcome.builder().modeUsed("MOCK").exitCode(-1).cancelled(true).build();
        });
        when(runMapper.findReadyRunIds(1)).thenReturn(Collections.emptyList());

        boolean result = orchestrator.executeRun(20L, "worker-A", () -> false);

        assertFalse(result);
        verify(executionEngine, atLeastOnce()).stopRun(20L);
        verify(runMapper, never()).completeWithFence(anyLong(), anyLong(), anyString(), any(), any(), any());
        verify(rateLimiter).releaseConcurrencySlot(1L, 20L, 1L);
    }

    @Test
    void budgetCircuitBreakSettlesPartialStreamingUsageWithDeterministicRequestId() {
        AfRun run = AfRun.builder()
            .id(55L).taskId(550L).projectId(1L).status("READY")
            .version(0).leaseToken(0L).attemptNo(0).build();
        AfScheduleTask task = AfScheduleTask.builder()
            .id(550L).projectId(1L).title("T55").prompt("P55").maxBudgetTokens(10000L).build();
        AfProject project = AfProject.builder()
            .id(1L).repoPath("D:/tmp/repo").defaultBranch("main").maxConcurrentRuns(3).dailyTokenLimit(1000000L).build();

        when(runMapper.findById(55L)).thenReturn(run);
        when(taskMapper.findById(550L)).thenReturn(task);
        when(projectMapper.findById(1L)).thenReturn(project);
        when(usageMapper.sumTodayTokensByProject(1L)).thenReturn(0L);
        when(rateLimiter.tryAcquireConcurrencySlot(1L, 55L, 1L, 3)).thenReturn(true);
        when(rateLimiter.tryAcquireRpm(1L)).thenReturn(true);
        when(runMapper.claimLeaseCas(55L, 0, 0L, "worker-A", 60)).thenReturn(1);
        when(worktreeManager.prepareWorktree(any(), eq(550L), eq(55L), any()))
            .thenReturn(GitWorktreeManager.WorktreeInfo.builder().branchName("agent/t550-r55").worktreePath(Path.of("D:/tmp/wt")).build());
        when(executionEngine.resolveMode(any())).thenReturn("LOCAL_CLAUDE");
        when(runMapper.completeWithFence(eq(55L), eq(1L), eq("FAILED"), isNull(), isNull(), contains("Token 预算熔断"))).thenReturn(1);
        when(runMapper.findReadyRunIds(1)).thenReturn(Collections.emptyList());

        when(executionEngine.execute(any(), any(), any(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Consumer<String> onLine = inv.getArgument(2);
            // Emit one assistant turn exceeding 10,000 budget, then simulate process killed before final result event
            onLine.accept("{\"type\":\"assistant\",\"message\":{\"id\":\"msg_1\",\"model\":\"deepseek-chat\"," +
                "\"usage\":{\"input_tokens\":12000,\"output_tokens\":3000},\"content\":[{\"type\":\"text\",\"text\":\"working\"}]}}");
            return AgentExecutionEngine.ExecutionOutcome.builder().modeUsed("LOCAL_CLAUDE").exitCode(-1).cancelled(true).build();
        });

        boolean ok = orchestrator.executeRun(55L, "worker-A", () -> false);

        assertTrue(ok);
        verify(executionEngine).stopRun(55L);
        ArgumentCaptor<AfUsage> usageCap = ArgumentCaptor.forClass(AfUsage.class);
        verify(usageMapper).insertIgnore(usageCap.capture());
        assertEquals("run-55-att-1-partial", usageCap.getValue().getRequestId());
        assertEquals(12000L, usageCap.getValue().getInputTokens());
        assertEquals(3000L, usageCap.getValue().getOutputTokens());
        verify(taskMapper).updateStatusIfCurrentRun(550L, 55L, "FAILED");
    }

    @Test
    void budgetExhaustedProjectDefersReadyRunToAvoidHeadOfLineSpin() {
        AfRun run = AfRun.builder().id(77L).taskId(770L).projectId(9L).status("READY").version(0).leaseToken(0L).build();
        AfScheduleTask task = AfScheduleTask.builder().id(770L).projectId(9L).title("T77").prompt("P77").build();
        AfProject project = AfProject.builder().id(9L).dailyTokenLimit(1000L).maxConcurrentRuns(3).build();

        when(runMapper.findById(77L)).thenReturn(run);
        when(taskMapper.findById(770L)).thenReturn(task);
        when(projectMapper.findById(9L)).thenReturn(project);
        when(usageMapper.sumTodayTokensByProject(9L)).thenReturn(1500L);

        boolean ok = orchestrator.executeRun(77L, "worker-A", () -> false);

        assertFalse(ok);
        verify(runMapper).deferReadyRun(77L, 60);
        verifyNoInteractions(rateLimiter);
    }
}
