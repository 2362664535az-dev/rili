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
import org.junit.jupiter.api.Timeout;
import org.mockito.Answers;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.any;

class ReconciliationDueTaskPaginationTest {

    private static final LocalDateTime DUE_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    @Test
    void activatesTailTaskAfterMoreThanOnePageOfBlockedDependencies() {
        Fixture fixture = new Fixture();
        fixture.add(100L, DUE_AT.minusDays(1), "FAILED", "[]");
        for (long id = 1; id <= 7; id++) {
            fixture.add(id, DUE_AT.plusMinutes(id), "SCHEDULED", "[100]");
        }
        fixture.add(8L, DUE_AT.plusHours(1), "SCHEDULED", "[]");

        int activated = fixture.service.activateDueTasks(2);

        assertEquals(1, activated, "blocked pages must not hide an independent due task");
        assertEquals(List.of(8L), fixture.queuedTaskIds);
        assertTrue(fixture.tasks.stream().filter(t -> t.getId() < 8)
            .allMatch(t -> "PENDING_DEPS".equals(t.getStatus())));
    }

    @Test
    void advancesPastBlockedTasksWithTheSameScheduledTimeWithoutSkippingIds() {
        Fixture fixture = new Fixture();
        fixture.add(100L, DUE_AT.minusDays(1), "FAILED", "[]");
        fixture.add(1L, DUE_AT, "PENDING_DEPS", "[100]");
        fixture.add(2L, DUE_AT, "PENDING_DEPS", "[100]");
        fixture.add(3L, DUE_AT, "SCHEDULED", "[]");
        fixture.add(4L, DUE_AT, "SCHEDULED", "[]");

        assertEquals(2, fixture.service.activateDueTasks(2));
        assertEquals(List.of(3L, 4L), fixture.queuedTaskIds);
    }

    @Test
    void countsOnlyActivationsAndPreservesDueOrderWhenEarlierRowsLeaveTheScan() {
        Fixture fixture = new Fixture();
        fixture.add(100L, DUE_AT.minusDays(1), "FAILED", "[]");
        fixture.add(1L, DUE_AT, "SCHEDULED", "[]");
        fixture.add(2L, DUE_AT.plusMinutes(1), "SCHEDULED", "[100]");
        fixture.add(3L, DUE_AT.plusMinutes(2), "SCHEDULED", "[]");
        fixture.add(4L, DUE_AT.plusMinutes(3), "SCHEDULED", "[]");

        assertEquals(2, fixture.service.activateDueTasks(2));
        assertEquals(List.of(1L, 3L), fixture.queuedTaskIds);
        assertEquals("PENDING_DEPS", fixture.task(2L).getStatus());
        assertEquals("SCHEDULED", fixture.task(4L).getStatus());
    }

    @Test
    @Timeout(5)
    void terminatesWhenEveryDueTaskIsBlocked() {
        Fixture fixture = new Fixture();
        fixture.add(100L, DUE_AT.minusDays(1), "FAILED", "[]");
        for (long id = 1; id <= 5; id++) {
            fixture.add(id, DUE_AT, "SCHEDULED", "[100]");
        }

        assertEquals(0, fixture.service.activateDueTasks(2));
        assertEquals(List.of(), fixture.queuedTaskIds);
        assertTrue(fixture.tasks.stream().filter(t -> t.getId() != 100)
            .allMatch(t -> "PENDING_DEPS".equals(t.getStatus())));
    }

    @Test
    void skipsAnOutdatedDueCandidateDeletedBeforeActivation() {
        Fixture fixture = new Fixture();
        fixture.add(1L, DUE_AT, "SCHEDULED", "[]");
        fixture.deletedBeforeActivation = 1L;

        assertEquals(0, fixture.service.activateDueTasks(2));
        assertTrue(fixture.runs.isEmpty(), "stale scan results must not create orphan Runs");
    }

    @Test
    void skipsCandidateAlreadyStartedManuallyBeforeActivation() {
        Fixture fixture = new Fixture();
        fixture.add(1L, DUE_AT, "SCHEDULED", "[]");
        fixture.startedBeforeActivation = 1L;

        assertEquals(0, fixture.service.activateDueTasks(2));
        assertTrue(fixture.runs.isEmpty(), "automatic dispatch must not create a second Run after manual launch");
    }

    private static class Fixture {
        final List<AfScheduleTask> tasks = new ArrayList<>();
        final List<Long> queuedTaskIds = new ArrayList<>();
        final Map<String, AfRun> runs = new HashMap<>();
        final ReconciliationService service;
        Long deletedBeforeActivation;
        Long startedBeforeActivation;

        Fixture() {
            AfScheduleTaskMapper taskMapper = mock(AfScheduleTaskMapper.class, call -> {
                switch (call.getMethod().getName()) {
                    case "findDueTasks":
                        return duePage(null, null, call.getArgument(0));
                    case "findDueTasksAfter":
                        return duePage(call.getArgument(0), call.getArgument(1), call.getArgument(2));
                    case "findByProjectId":
                        return tasks;
                    case "findDueTaskById": {
                        Long id = call.getArgument(0);
                        if (id.equals(deletedBeforeActivation) || id.equals(startedBeforeActivation)) return null;
                        return task(id);
                    }
                    case "markPendingDependencies": {
                        AfScheduleTask task = task(call.getArgument(0));
                        if (!"SCHEDULED".equals(task.getStatus())) return 0;
                        task.setStatus("PENDING_DEPS");
                        return 1;
                    }
                    case "updateStatusAndRunId": {
                        AfScheduleTask task = task(call.getArgument(0));
                        task.setStatus(call.getArgument(1));
                        task.setCurrentRunId(call.getArgument(2));
                        queuedTaskIds.add(task.getId());
                        return 1;
                    }
                    default:
                        return Answers.RETURNS_DEFAULTS.answer(call);
                }
            });
            AfRunMapper runMapper = mock(AfRunMapper.class, call -> {
                switch (call.getMethod().getName()) {
                    case "insertIgnore": {
                        AfRun run = call.getArgument(0);
                        if (runs.containsKey(run.getIdempotencyKey())) return 0;
                        run.setId((long) runs.size() + 1);
                        runs.put(run.getIdempotencyKey(), run);
                        return 1;
                    }
                    case "findByIdempotencyKey":
                        return runs.get(call.getArgument(0));
                    default:
                        return Answers.RETURNS_DEFAULTS.answer(call);
                }
            });
            AfProjectMapper projectMapper = mock(AfProjectMapper.class, call ->
                "lockByIdForUpdate".equals(call.getMethod().getName())
                    ? AfProject.builder().id(call.getArgument(0)).build() : Answers.RETURNS_DEFAULTS.answer(call));
            TransactionTemplate transactions = mock(TransactionTemplate.class);
            doAnswer(call -> ((TransactionCallback<?>) call.getArgument(0))
                .doInTransaction(new SimpleTransactionStatus())).when(transactions).execute(any());
            service = new ReconciliationService(taskMapper, runMapper, projectMapper,
                mock(AfApprovalLogMapper.class), new DagValidator(new ObjectMapper()),
                mock(AgentExecutionEngine.class), mock(GitWorktreeManager.class),
                mock(RedisRateLimiter.class), mock(EventPublisherService.class),
                new AgentFlowProperties(), mock(AgentFlowMetrics.class), transactions);
        }

        void add(long id, LocalDateTime scheduledAt, String status, String deps) {
            tasks.add(AfScheduleTask.builder().id(id).projectId(1L).scheduleType("ONCE")
                .scheduledAt(scheduledAt).endAt(scheduledAt.plusHours(1))
                .status(status).dependsOnJson(deps).build());
        }

        AfScheduleTask task(Long id) {
            return tasks.stream().filter(task -> task.getId().equals(id)).findFirst().orElseThrow();
        }

        List<AfScheduleTask> duePage(LocalDateTime afterScheduledAt, Long afterId, int limit) {
            return tasks.stream()
                .filter(task -> List.of("SCHEDULED", "PENDING_DEPS").contains(task.getStatus()))
                .filter(task -> afterScheduledAt == null || task.getScheduledAt().isAfter(afterScheduledAt)
                    || (task.getScheduledAt().equals(afterScheduledAt) && task.getId() > afterId))
                .sorted(Comparator.comparing(AfScheduleTask::getScheduledAt).thenComparing(AfScheduleTask::getId))
                .limit(limit).toList();
        }
    }
}
