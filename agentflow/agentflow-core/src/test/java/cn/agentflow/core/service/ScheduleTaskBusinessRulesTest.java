package cn.agentflow.core.service;

import cn.agentflow.api.dto.UpdateTaskRequest;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.mapper.AfProjectMapper;
import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.mapper.AfScheduleTaskMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduleTaskBusinessRulesTest {
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 1, 10, 0);
    private final AfProjectMapper projectMapper = mock(AfProjectMapper.class);
    private final AfScheduleTaskMapper taskMapper = mock(AfScheduleTaskMapper.class);
    private final AfRunMapper runMapper = mock(AfRunMapper.class);
    private final ScheduleTaskService service = new ScheduleTaskService(
        projectMapper, taskMapper, runMapper, new DagValidator(new ObjectMapper()),
        mock(ReconciliationService.class), mock(EventPublisherService.class));
    private final AfScheduleTask task = AfScheduleTask.builder()
        .id(1L).projectId(9L).status("SCHEDULED").version(0)
        .scheduleType("ONCE").scheduledAt(START).endAt(START.plusHours(1)).build();

    @BeforeEach
    void setUp() {
        when(taskMapper.findProjectId(1L)).thenReturn(9L);
        when(taskMapper.findById(1L)).thenReturn(task);
        when(projectMapper.lockByIdForUpdate(9L)).thenReturn(AfProject.builder().id(9L).build());
    }

    @Test
    void partialEditCannotMoveStartPastExistingEnd() {
        UpdateTaskRequest request = patch();
        request.setScheduledAt(START.plusHours(2));

        assertThatThrownBy(() -> service.updateTask(1L, request))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("结束时间");
        verify(taskMapper, never()).updateWithVersion(any());
    }

    @Test
    void changingToRecurringRequiresCronExpression() {
        UpdateTaskRequest request = patch();
        request.setScheduleType("CRON");

        assertThatThrownBy(() -> service.updateTask(1L, request))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Cron");
        verify(taskMapper, never()).updateWithVersion(any());
    }

    @Test
    void cannotDeleteTaskReferencedByAnotherSchedule() {
        when(taskMapper.findByProjectId(9L)).thenReturn(List.of(task,
            AfScheduleTask.builder().id(2L).projectId(9L).dependsOnJson("[1]").build()));

        assertThatThrownBy(() -> service.deleteTask(1L))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("依赖");
        verify(taskMapper, never()).deleteById(1L);
    }

    @Test
    void cannotDeleteTaskWithExecutionHistory() {
        when(runMapper.findByTaskId(1L)).thenReturn(List.of(AfRun.builder().id(10L).status("SUCCEEDED").build()));

        assertThatThrownBy(() -> service.deleteTask(1L))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("执行记录");
        verify(taskMapper, never()).deleteById(1L);
    }

    @Test
    void canDeleteUnreferencedTaskWithoutExecutionHistory() {
        when(taskMapper.findByProjectId(9L)).thenReturn(List.of(task));
        when(taskMapper.deleteById(1L)).thenReturn(1);

        service.deleteTask(1L);

        verify(taskMapper).deleteById(1L);
    }

    private static UpdateTaskRequest patch() {
        UpdateTaskRequest request = new UpdateTaskRequest();
        request.setVersion(0);
        return request;
    }
}
