package cn.agentflow.server.controller;

import cn.agentflow.api.dto.ApiResponse;
import cn.agentflow.api.dto.ApprovalRequest;
import cn.agentflow.api.dto.DiffResponse;
import cn.agentflow.core.entity.AfAgentEvent;
import cn.agentflow.core.entity.AfApprovalLog;
import cn.agentflow.core.entity.AfRun;
import cn.agentflow.core.mapper.AfAgentEventMapper;
import cn.agentflow.core.mapper.AfApprovalLogMapper;
import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.service.ApprovalService;
import cn.agentflow.server.auth.AuthContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class RunController {

    private final AfRunMapper runMapper;
    private final AfAgentEventMapper eventMapper;
    private final AfApprovalLogMapper approvalLogMapper;
    private final ApprovalService approvalService;

    @GetMapping("/projects/{projectId}/runs")
    public ApiResponse<List<AfRun>> listProjectRuns(@PathVariable Long projectId,
                                                    @RequestParam(defaultValue = "30") int limit) {
        return ApiResponse.ok(runMapper.findRecentByProjectId(projectId, limit));
    }

    @GetMapping("/runs/{runId}")
    public ApiResponse<AfRun> getRun(@PathVariable Long runId) {
        AfRun run = runMapper.findById(runId);
        if (run == null) {
            throw new IllegalArgumentException("Run 不存在: " + runId);
        }
        return ApiResponse.ok(run);
    }

    @GetMapping("/runs/{runId}/events")
    public ApiResponse<List<AfAgentEvent>> getRunEvents(@PathVariable Long runId) {
        return ApiResponse.ok(eventMapper.findByRunId(runId));
    }

    @GetMapping("/runs/{runId}/approvals")
    public ApiResponse<List<AfApprovalLog>> getRunApprovals(@PathVariable Long runId) {
        return ApiResponse.ok(approvalLogMapper.findByRunId(runId));
    }

    @GetMapping("/runs/{runId}/diff")
    public ApiResponse<DiffResponse> getRunDiff(@PathVariable Long runId) {
        return ApiResponse.ok(approvalService.getRunDiff(runId));
    }

    @PostMapping("/runs/{runId}/approve")
    public ApiResponse<Map<String, Object>> approveRun(@PathVariable Long runId,
                                                       @Valid @RequestBody ApprovalRequest req) {
        if (!AuthContext.isAdmin()) {
            throw new SecurityException("权限不足：仅实验室管理员 (ADMIN) 可批准高危代码合并至主分支，普通成员可先提交打回意见或联系组长审批");
        }
        req.setReviewerId(AuthContext.get().getMemberId());
        return ApiResponse.ok(approvalService.approveAndMerge(runId, req));
    }

    @PostMapping("/runs/{runId}/reject")
    public ApiResponse<AfRun> rejectRun(@PathVariable Long runId,
                                        @Valid @RequestBody ApprovalRequest req) {
        if (AuthContext.get() != null) {
            req.setReviewerId(AuthContext.get().getMemberId());
        }
        return ApiResponse.ok(approvalService.rejectAndRequeue(runId, req));
    }

    @PostMapping("/runs/{runId}/cancel")
    public ApiResponse<Void> cancelRun(@PathVariable Long runId) {
        approvalService.cancelRun(runId);
        return ApiResponse.ok(null);
    }
}
