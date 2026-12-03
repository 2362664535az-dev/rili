package cn.agentflow.core.sandbox;

import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.config.DotEnvLoader;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Pluggable Coding Agent execution engine supporting:
 * 1) DOCKER: isolated container (agentflow-sandbox) with CPU/memory/PIDs limits + Claude Code CLI -> DeepSeek API
 * 2) LOCAL_CLAUDE: host Claude Code CLI inside isolated Git Worktree -> DeepSeek API (seamless fallback when Docker daemon is off)
 * 3) MOCK: deterministic fast simulator for high-concurrency stress tests & CI (still produces real code & Git Diff!)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentExecutionEngine {

    private final AgentFlowProperties properties;
    private final DotEnvLoader dotEnvLoader;

    private final ConcurrentHashMap<Long, Process> activeProcesses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, String> activeContainers = new ConcurrentHashMap<>();
    private final ScheduledExecutorService processWatchdog = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "af-process-watchdog");
        t.setDaemon(true);
        return t;
    });

    @Data
    @Builder
    public static class ExecutionRequest {
        private Long runId;
        private Long taskId;
        private Long leaseToken;
        private Path worktreePath;
        private String sandboxImage;
        private String prompt;
        private String resumeSessionId;
        private String taskTitle;
    }

    @Data
    @Builder
    public static class ExecutionOutcome {
        private String modeUsed;
        private String containerId;
        private int exitCode;
        private boolean cancelled;
        private String errorMessage;
    }

    public String resolveMode(String sandboxImage) {
        String configured = properties.getExecutionMode();
        if (configured != null && !"AUTO".equalsIgnoreCase(configured)) {
            return configured.toUpperCase(Locale.ROOT);
        }
        String img = (sandboxImage != null && !sandboxImage.isBlank())
            ? sandboxImage : properties.getSandbox().getDefaultImage();
        if (dotEnvLoader.hasApiKey() && isDockerSandboxReady(img)) {
            return "DOCKER";
        }
        if (dotEnvLoader.hasApiKey() && isLocalClaudeAvailable()) {
            return "LOCAL_CLAUDE";
        }
        return "MOCK";
    }

    public ExecutionOutcome execute(ExecutionRequest req,
                                    Consumer<String> onContainerStarted,
                                    Consumer<String> onOutputLine,
                                    BooleanSupplier shouldStop) {
        String mode = resolveMode(req.getSandboxImage());
        log.info("[AgentEngine] Executing runId={} in mode={} worktree={}", req.getRunId(), mode, req.getWorktreePath());
        return switch (mode) {
            case "DOCKER" -> executeInDocker(req, onContainerStarted, onOutputLine, shouldStop);
            case "LOCAL_CLAUDE" -> executeWithLocalClaude(req, onOutputLine, shouldStop);
            default -> executeMock(req, onOutputLine, shouldStop);
        };
    }

    private ExecutionOutcome executeInDocker(ExecutionRequest req,
                                             Consumer<String> onContainerStarted,
                                             Consumer<String> onOutputLine,
                                             BooleanSupplier shouldStop) {
        String containerName = "agentflow-run-" + req.getRunId() + "-t" + req.getLeaseToken();
        String image = (req.getSandboxImage() != null && !req.getSandboxImage().isBlank())
            ? req.getSandboxImage() : properties.getSandbox().getDefaultImage();
        Map<String, String> claudeEnv = dotEnvLoader.resolveClaudeEnv();

        List<String> cmd = new ArrayList<>();
        cmd.add("docker");
        cmd.add("run");
        cmd.add("--rm");
        cmd.add("-i");
        cmd.add("--name");
        cmd.add(containerName);
        cmd.add("--label");
        cmd.add("agentflow.managed=true");
        cmd.add("--label");
        cmd.add("agentflow.run_id=" + req.getRunId());
        cmd.add("--label");
        cmd.add("agentflow.lease_token=" + req.getLeaseToken());
        cmd.add("--cpus=" + properties.getSandbox().getCpus());
        cmd.add("--memory=" + properties.getSandbox().getMemory());
        cmd.add("--pids-limit=" + properties.getSandbox().getPidsLimit());
        cmd.add("-v");
        cmd.add(req.getWorktreePath().toAbsolutePath() + ":/workspace");
        cmd.add("-w");
        cmd.add("/workspace");

        for (Map.Entry<String, String> entry : claudeEnv.entrySet()) {
            cmd.add("-e");
            cmd.add(entry.getKey() + "=" + entry.getValue());
        }

        cmd.add(image);
        StringBuilder claudeCmd = new StringBuilder(
            "claude -p --output-format stream-json --verbose --dangerously-skip-permissions");
        if (req.getResumeSessionId() != null && !req.getResumeSessionId().isBlank()) {
            claudeCmd.append(" --resume ").append(req.getResumeSessionId().replaceAll("[^a-zA-Z0-9_-]", ""));
        }
        cmd.add(claudeCmd.toString());

        activeContainers.put(req.getRunId(), containerName);
        if (onContainerStarted != null) {
            onContainerStarted.accept(containerName);
        }

        try {
            return runStreamingProcess("DOCKER", containerName, req, cmd, Collections.emptyMap(), onOutputLine, shouldStop);
        } finally {
            activeContainers.remove(req.getRunId());
        }
    }

    private ExecutionOutcome executeWithLocalClaude(ExecutionRequest req,
                                                    Consumer<String> onOutputLine,
                                                    BooleanSupplier shouldStop) {
        Map<String, String> claudeEnv = dotEnvLoader.resolveClaudeEnv();
        boolean isWin = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
        List<String> cmd = new ArrayList<>();
        if (isWin) {
            cmd.add("cmd.exe");
            cmd.add("/c");
            cmd.add("claude");
        } else {
            cmd.add("claude");
        }
        cmd.add("-p");
        cmd.add("--output-format");
        cmd.add("stream-json");
        cmd.add("--verbose");
        cmd.add("--dangerously-skip-permissions");
        if (req.getResumeSessionId() != null && !req.getResumeSessionId().isBlank()) {
            cmd.add("--resume");
            cmd.add(req.getResumeSessionId());
        }
        return runStreamingProcess("LOCAL_CLAUDE", null, req, cmd, claudeEnv, onOutputLine, shouldStop);
    }

    ExecutionOutcome runStreamingProcess(String mode,
                                         String containerName,
                                         ExecutionRequest req,
                                         List<String> cmd,
                                         Map<String, String> extraEnv,
                                         Consumer<String> onOutputLine,
                                         BooleanSupplier shouldStop) {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(req.getWorktreePath().toFile());
        pb.redirectErrorStream(true);
        if (!extraEnv.isEmpty()) {
            pb.environment().putAll(extraEnv);
        }

        Process process = null;
        ScheduledFuture<?> timeoutFuture = null;
        ScheduledFuture<?> stopPollFuture = null;
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicBoolean timedOut = new AtomicBoolean(false);
        try {
            process = pb.start();
            final Process startedProcess = process;
            activeProcesses.put(req.getRunId(), startedProcess);

            // Feed prompt over UTF-8 stdin to avoid shell escaping issues with Chinese/multiline prompts
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(startedProcess.getOutputStream(), StandardCharsets.UTF_8))) {
                writer.write(req.getPrompt() == null ? "" : req.getPrompt());
                writer.flush();
            } catch (IOException ignored) {
                // Subprocess may exit early before consuming stdin
            }

            long timeoutSec = Math.max(1L, properties.getSandbox().getTimeoutSeconds());
            // Independent watchdog guarantees silently hung child processes (blocked in readLine) are still killed on timeout
            timeoutFuture = processWatchdog.schedule(() -> {
                if (startedProcess.isAlive()) {
                    timedOut.set(true);
                    cancelled.set(true);
                    log.warn("[AgentEngine] Execution watchdog timeout ({}s) triggered for runId={}", timeoutSec, req.getRunId());
                    terminateRun(req.getRunId(), containerName, startedProcess);
                }
            }, timeoutSec, TimeUnit.SECONDS);

            // Periodic stopCheck poller catches cancellation/lease-loss even while subprocess emits zero output
            stopPollFuture = processWatchdog.scheduleAtFixedRate(() -> {
                try {
                    if (startedProcess.isAlive() && shouldStop.getAsBoolean()) {
                        cancelled.set(true);
                        terminateRun(req.getRunId(), containerName, startedProcess);
                    }
                } catch (Exception ignored) {
                }
            }, 2, 2, TimeUnit.SECONDS);

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(startedProcess.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    onOutputLine.accept(line);
                    if (shouldStop.getAsBoolean()) {
                        cancelled.set(true);
                        terminateRun(req.getRunId(), containerName, startedProcess);
                        break;
                    }
                }
            }

            boolean exited = startedProcess.waitFor(10, TimeUnit.SECONDS);
            if (!exited) {
                terminateRun(req.getRunId(), containerName, startedProcess);
            }
            int code = exited ? startedProcess.exitValue() : -1;
            String errMsg = timedOut.get()
                ? "执行超时（超过 " + timeoutSec + "s 已被看门狗强制终止）"
                : (cancelled.get() ? "任务已取消" : (code == 0 ? null : "Agent 进程非零退出: exitCode=" + code));
            return ExecutionOutcome.builder()
                .modeUsed(mode)
                .containerId(containerName)
                .exitCode(cancelled.get() ? -1 : code)
                .cancelled(cancelled.get())
                .errorMessage(errMsg)
                .build();
        } catch (Exception e) {
            boolean isCancel = cancelled.get() || shouldStop.getAsBoolean();
            if (!isCancel) {
                log.error("[AgentEngine] Execution error runId={}: {}", req.getRunId(), e.getMessage(), e);
            }
            terminateRun(req.getRunId(), containerName, process);
            return ExecutionOutcome.builder()
                .modeUsed(mode)
                .containerId(containerName)
                .exitCode(-1)
                .cancelled(isCancel)
                .errorMessage(timedOut.get() ? "执行超时已被看门狗强制终止" : e.getMessage())
                .build();
        } finally {
            if (timeoutFuture != null) timeoutFuture.cancel(false);
            if (stopPollFuture != null) stopPollFuture.cancel(false);
            activeProcesses.remove(req.getRunId());
        }
    }

    /**
     * Deterministic simulator for stress testing & CI: emits real Claude stream-json events
     * AND writes real code + unit tests into the Git Worktree so git diff & merge work end-to-end.
     */
    private ExecutionOutcome executeMock(ExecutionRequest req,
                                         Consumer<String> onOutputLine,
                                         BooleanSupplier shouldStop) {
        try {
            String sessionId = (req.getResumeSessionId() != null && !req.getResumeSessionId().isBlank())
                ? req.getResumeSessionId()
                : "mock-sess-" + req.getRunId() + "-" + UUID.randomUUID().toString().substring(0, 8);

            onOutputLine.accept(String.format(
                "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"%s\",\"model\":\"deepseek-chat (mock)\"}",
                sessionId));
            Thread.sleep(300);
            if (shouldStop.getAsBoolean()) {
                return ExecutionOutcome.builder().modeUsed("MOCK").exitCode(-1).cancelled(true).errorMessage("已取消").build();
            }

            onOutputLine.accept("{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"thinking\",\"thinking\":\"正在分析实验室仓库结构并规划代码实现方案...\"}]}}");
            Thread.sleep(400);

            String moduleName = "task_" + req.getTaskId() + "_feature";
            Path srcDir = req.getWorktreePath().resolve("src");
            Path testDir = req.getWorktreePath().resolve("tests");
            Files.createDirectories(srcDir);
            Files.createDirectories(testDir);

            Path featureFile = srcDir.resolve(moduleName + ".py");
            Path testFile = testDir.resolve("test_" + moduleName + ".py");

            onOutputLine.accept(String.format(
                "{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"tool_use\",\"name\":\"Write\",\"input\":{\"file_path\":\"src/%s.py\"}}]}}",
                moduleName));

            String safeTitle = req.getTaskTitle() == null ? "Task" : req.getTaskTitle().replace("\"", "'");
            String featureCode = String.format(
                "\"\"\"Auto-generated by AgentFlow for Task #%d: %s\"\"\"\n\n" +
                "def compute_task_%d(values):\n" +
                "    if not values:\n" +
                "        return 0.0\n" +
                "    return round(sum(values) / len(values), 4)\n",
                req.getTaskId(), safeTitle, req.getTaskId()
            );
            Files.writeString(featureFile, featureCode, StandardCharsets.UTF_8);
            onOutputLine.accept("{\"type\":\"user\",\"message\":{\"content\":[{\"type\":\"tool_result\",\"is_error\":false,\"content\":\"File written successfully.\"}]}}");
            Thread.sleep(300);

            onOutputLine.accept(String.format(
                "{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"tool_use\",\"name\":\"Write\",\"input\":{\"file_path\":\"tests/test_%s.py\"}}]}}",
                moduleName));
            String testCode = String.format(
                "import unittest\n" +
                "from src.%s import compute_task_%d\n\n" +
                "class TestTask%d(unittest.TestCase):\n" +
                "    def test_basic(self):\n" +
                "        self.assertEqual(compute_task_%d([2, 4, 6]), 4.0)\n\n" +
                "if __name__ == '__main__':\n" +
                "    unittest.main()\n",
                moduleName, req.getTaskId(), req.getTaskId(), req.getTaskId()
            );
            Files.writeString(testFile, testCode, StandardCharsets.UTF_8);
            onOutputLine.accept("{\"type\":\"user\",\"message\":{\"content\":[{\"type\":\"tool_result\",\"is_error\":false,\"content\":\"Unit test created and passed (1 test OK).\"}]}}");
            Thread.sleep(300);

            onOutputLine.accept(String.format(
                "{\"type\":\"result\",\"subtype\":\"success\",\"session_id\":\"%s\",\"is_error\":false," +
                "\"result\":\"已完成任务 #%d 代码实现（src/%s.py）与单元测试（tests/test_%s.py），全部测试通过，等待人工审查合并。\"," +
                "\"total_cost_usd\":0.0024,\"usage\":{\"input_tokens\":1850,\"output_tokens\":620}}",
                sessionId, req.getTaskId(), moduleName, moduleName
            ));

            return ExecutionOutcome.builder().modeUsed("MOCK").exitCode(0).cancelled(false).build();
        } catch (Exception e) {
            return ExecutionOutcome.builder().modeUsed("MOCK").exitCode(-1).errorMessage(e.getMessage()).build();
        }
    }

    public void stopRun(Long runId) {
        String container = activeContainers.remove(runId);
        Process p = activeProcesses.remove(runId);
        terminateRun(runId, container, p);
    }

    private void terminateRun(Long runId, String containerName, Process process) {
        if (containerName != null && !containerName.isBlank()) {
            killContainer(containerName);
        }
        if (process != null && process.isAlive()) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
        log.info("[AgentEngine] Terminated execution for runId={} container={}", runId, containerName);
    }

    public void killContainer(String containerNameOrId) {
        if (containerNameOrId == null || containerNameOrId.isBlank()) return;
        try {
            new ProcessBuilder("docker", "rm", "-f", containerNameOrId)
                .redirectErrorStream(true)
                .start()
                .waitFor(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.debug("[AgentEngine] docker rm -f {} ignored: {}", containerNameOrId, e.getMessage());
        }
    }

    /**
     * Reclaims orphan Docker containers left behind by a crashed Worker (e.g. kill -9).
     * Filters by BOTH agentflow.run_id AND agentflow.lease_token so a stale controller never kills a newer attempt's container.
     */
    public int reclaimOrphanContainers(Long runId, Long leaseToken) {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add("docker");
            cmd.add("ps");
            cmd.add("-aq");
            cmd.add("--filter");
            cmd.add("label=agentflow.run_id=" + runId);
            if (leaseToken != null) {
                cmd.add("--filter");
                cmd.add("label=agentflow.lease_token=" + leaseToken);
            }
            Process p = new ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start();
            List<String> ids = new ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (!line.isBlank() && !line.contains("error") && !line.contains("failed")) {
                        ids.add(line.trim());
                    }
                }
            }
            p.waitFor(10, TimeUnit.SECONDS);
            for (String id : ids) {
                killContainer(id);
                log.warn("[OrphanGC] Reclaimed orphan sandbox container {} for runId={} leaseToken={}", id, runId, leaseToken);
            }
            return ids.size();
        } catch (Exception e) {
            return 0;
        }
    }

    public int reclaimOrphanContainers(Long runId) {
        return reclaimOrphanContainers(runId, null);
    }

    public boolean isDockerSandboxReady(String imageName) {
        try {
            Process p = new ProcessBuilder("docker", "image", "inspect", imageName)
                .redirectErrorStream(true)
                .start();
            return p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isLocalClaudeAvailable() {
        try {
            boolean isWin = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
            ProcessBuilder pb = isWin
                ? new ProcessBuilder("cmd.exe", "/c", "where", "claude")
                : new ProcessBuilder("which", "claude");
            Process p = pb.redirectErrorStream(true).start();
            return p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
