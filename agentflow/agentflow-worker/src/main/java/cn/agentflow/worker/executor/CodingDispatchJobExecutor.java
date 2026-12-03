package cn.agentflow.worker.executor;

import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.sandbox.AgentExecutionEngine;
import cn.agentflow.core.sandbox.CodingRunOrchestrator;
import cn.ponfee.disjob.worker.executor.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.util.Collections;
import java.util.List;

/**
 * Coding execution job running on the {@code agentflow-coding} worker group.
 * Overrides {@link #split(SplitParam)} to fan out multiple READY runs across coding workers
 * in parallel, and overrides {@link #onStop()} to immediately terminate running sandbox containers.
 */
@Slf4j
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
@RequiredArgsConstructor
public class CodingDispatchJobExecutor extends JobExecutor {

    private final AfRunMapper runMapper;
    private final CodingRunOrchestrator orchestrator;
    private final AgentExecutionEngine executionEngine;
    private final ObjectMapper objectMapper;

    @Value("${server.port:8081}")
    private int serverPort;

    private volatile Long activeRunId;

    @Override
    public List<String> split(SplitParam param) {
        int batchSize = 20;
        try {
            if (param.getJobParam() != null && !param.getJobParam().isBlank()) {
                JsonNode node = objectMapper.readTree(param.getJobParam());
                batchSize = node.path("batchSize").asInt(20);
            }
        } catch (Exception ignored) {
        }

        List<Long> readyRunIds = runMapper.findReadyRunIds(batchSize);
        if (readyRunIds == null || readyRunIds.isEmpty()) {
            return Collections.singletonList("{\"noop\":true}");
        }

        log.info("[CodingDispatch] Splitting {} READY runs across {} coding workers: {}",
            readyRunIds.size(), param.getWorkerCount(), readyRunIds);
        return readyRunIds.stream()
            .map(id -> "{\"runId\":" + id + "}")
            .toList();
    }

    @Override
    public ExecutionResult execute(ExecutionTask task, Savepoint savepoint) throws Exception {
        if (task.getTaskParam() == null || task.getTaskParam().isBlank()) {
            return ExecutionResult.success("empty");
        }
        JsonNode node = objectMapper.readTree(task.getTaskParam());
        if (node.path("noop").asBoolean(false) || !node.has("runId")) {
            return ExecutionResult.success("noop");
        }

        long runId = node.get("runId").asLong();
        this.activeRunId = runId;
        String workerId = "coding-worker:" + serverPort + "@" + ManagementFactory.getRuntimeMXBean().getName();

        try {
            boolean executed = orchestrator.executeRun(runId, workerId, this::isStopped);
            if (isStopped()) {
                pauseIfStopped(savepoint, "{\"runId\":" + runId + ",\"status\":\"PAUSED\"}");
            }
            return ExecutionResult.success(executed ? "executed runId=" + runId : "skipped runId=" + runId);
        } finally {
            this.activeRunId = null;
        }
    }

    @Override
    protected void onStop() {
        Long runId = this.activeRunId;
        if (runId != null) {
            log.warn("[CodingDispatch] Disjob stop signal received! Terminating sandbox for runId={}", runId);
            executionEngine.stopRun(runId);
        }
    }
}
