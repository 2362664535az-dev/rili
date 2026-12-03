package cn.agentflow.server.controller;

import cn.agentflow.api.dto.ApiResponse;
import cn.agentflow.api.dto.CreateProjectRequest;
import cn.agentflow.core.config.DotEnvLoader;
import cn.agentflow.core.entity.AfMember;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.mapper.AfMemberMapper;
import cn.agentflow.core.mapper.AfProjectMapper;
import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.mapper.AfUsageMapper;
import cn.agentflow.core.sandbox.AgentExecutionEngine;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ProjectController {

    private final AfProjectMapper projectMapper;
    private final AfMemberMapper memberMapper;
    private final AfUsageMapper usageMapper;
    private final AfRunMapper runMapper;
    private final AgentExecutionEngine executionEngine;
    private final DotEnvLoader dotEnvLoader;

    @GetMapping("/members")
    public ApiResponse<List<AfMember>> listMembers() {
        return ApiResponse.ok(memberMapper.findAll());
    }

    @GetMapping("/projects")
    public ApiResponse<List<AfProject>> listProjects() {
        return ApiResponse.ok(projectMapper.findAll());
    }

    @PostMapping("/projects")
    public ApiResponse<AfProject> createProject(@Valid @RequestBody CreateProjectRequest req) {
        Path repo = Path.of(req.getRepoPath()).toAbsolutePath().normalize();
        if (!Files.isDirectory(repo.resolve(".git"))) {
            throw new IllegalArgumentException("指定路径不是合法的 Git 仓库: " + repo);
        }
        AfProject project = AfProject.builder()
            .name(req.getName().trim())
            .description(req.getDescription())
            .repoPath(repo.toString())
            .defaultBranch(req.getDefaultBranch() == null ? "main" : req.getDefaultBranch())
            .sandboxImage(req.getSandboxImage() == null ? "agentflow-sandbox:latest" : req.getSandboxImage())
            .maxConcurrentRuns(req.getMaxConcurrentRuns() == null ? 3 : req.getMaxConcurrentRuns())
            .dailyTokenLimit(req.getDailyTokenLimit() == null ? 2000000L : req.getDailyTokenLimit())
            .build();
        projectMapper.insert(project);
        return ApiResponse.ok(projectMapper.findById(project.getId()));
    }

    @PostMapping("/projects/init-demo")
    public ApiResponse<AfProject> initDemoProject() {
        AfProject existing = projectMapper.findByName("Lab-Metrics-Demo");
        if (existing != null) {
            return ApiResponse.ok(existing);
        }
        Path demoRepo = Path.of("D:/rilixiangmu01/demo-lab-repo");
        if (!Files.isDirectory(demoRepo.resolve(".git"))) {
            throw new IllegalStateException("演示仓库不存在，请先运行 scripts/init-demo-repo.ps1: " + demoRepo);
        }
        AfProject project = AfProject.builder()
            .name("Lab-Metrics-Demo")
            .description("实验室 Python 算法指标与单元测试演示仓库（支持多 Agent 并发拉分支开发）")
            .repoPath(demoRepo.toString())
            .defaultBranch("main")
            .sandboxImage("agentflow-sandbox:latest")
            .maxConcurrentRuns(3)
            .dailyTokenLimit(2000000L)
            .build();
        projectMapper.insert(project);
        return ApiResponse.ok(projectMapper.findById(project.getId()));
    }

    @GetMapping("/projects/{projectId}/stats")
    public ApiResponse<Map<String, Object>> projectStats(@PathVariable Long projectId) {
        AfProject project = projectMapper.findById(projectId);
        if (project == null) {
            throw new IllegalArgumentException("项目不存在: " + projectId);
        }
        long todayTokens = usageMapper.sumTodayTokensByProject(projectId);
        int runningCount = runMapper.countRunningByProject(projectId);
        String activeMode = executionEngine.resolveMode(project.getSandboxImage());
        return ApiResponse.ok(Map.of(
            "projectId", projectId,
            "todayTokens", todayTokens,
            "dailyTokenLimit", project.getDailyTokenLimit(),
            "runningCount", runningCount,
            "maxConcurrentRuns", project.getMaxConcurrentRuns(),
            "executionMode", activeMode,
            "apiKeyConfigured", dotEnvLoader.hasApiKey()
        ));
    }
}
