package cn.agentflow.server.controller;

import cn.agentflow.api.dto.ApiResponse;
import cn.agentflow.api.dto.CreateTaskRequest;
import cn.agentflow.api.dto.UpdateTaskRequest;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.entity.AfScheduleTask;
import cn.agentflow.core.service.ScheduleTaskService;
import cn.agentflow.server.auth.AuthContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ScheduleTaskController {

    private final ScheduleTaskService taskService;

    @GetMapping("/projects/{projectId}/tasks")
    public ApiResponse<List<AfScheduleTask>> listTasks(
        @PathVariable Long projectId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to
    ) {
        return ApiResponse.ok(taskService.listTasks(projectId, from, to));
    }

    @PostMapping("/projects/{projectId}/tasks")
    public ApiResponse<AfScheduleTask> createTask(@PathVariable Long projectId,
                                                  @Valid @RequestBody CreateTaskRequest req) {
        if (AuthContext.get() != null) {
            req.setCreatorId(AuthContext.get().getMemberId());
        } else if (req.getCreatorId() == null) {
            req.setCreatorId(1L);
        }
        return ApiResponse.ok(taskService.createTask(projectId, req));
    }

    @PatchMapping("/tasks/{taskId}")
    public ApiResponse<AfScheduleTask> updateTask(@PathVariable Long taskId,
                                                  @Valid @RequestBody UpdateTaskRequest req) {
        return ApiResponse.ok(taskService.updateTask(taskId, req));
    }

    @PostMapping("/tasks/{taskId}/trigger-now")
    public ApiResponse<AfRun> triggerNow(@PathVariable Long taskId) {
        return ApiResponse.ok(taskService.triggerNow(taskId));
    }

    @DeleteMapping("/tasks/{taskId}")
    public ApiResponse<Void> deleteTask(@PathVariable Long taskId) {
        taskService.deleteTask(taskId);
        return ApiResponse.ok(null);
    }
}
