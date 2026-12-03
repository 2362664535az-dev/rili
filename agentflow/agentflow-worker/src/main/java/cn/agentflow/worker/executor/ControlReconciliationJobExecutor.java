package cn.agentflow.worker.executor;

import cn.agentflow.core.service.ReconciliationService;
import cn.ponfee.disjob.worker.executor.ExecutionResult;
import cn.ponfee.disjob.worker.executor.ExecutionTask;
import cn.ponfee.disjob.worker.executor.JobExecutor;
import cn.ponfee.disjob.worker.executor.Savepoint;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Control-plane reconciliation job running on the {@code agentflow-control} worker group:
 * 1) Activates due scheduled tasks whose DAG dependencies are satisfied;
 * 2) Reclaims expired leases and orphan sandbox containers after worker crashes.
 */
@Slf4j
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
@RequiredArgsConstructor
public class ControlReconciliationJobExecutor extends JobExecutor {

    private final ReconciliationService reconciliationService;
    private final ObjectMapper objectMapper;

    @Override
    public ExecutionResult execute(ExecutionTask task, Savepoint savepoint) {
        int batchSize = 50;
        try {
            if (task.getTaskParam() != null && !task.getTaskParam().isBlank()) {
                JsonNode node = objectMapper.readTree(task.getTaskParam());
                batchSize = node.path("batchSize").asInt(50);
            }
        } catch (Exception ignored) {
        }

        Map<String, Integer> stats = reconciliationService.reconcileOnce(batchSize);
        if (stats.getOrDefault("triggered", 0) > 0 || stats.getOrDefault("reclaimed", 0) > 0) {
            log.info("[ControlReconciliation] taskId={} result={}", task.getTaskId(), stats);
        }
        return ExecutionResult.success("triggered=" + stats.get("triggered") + ", reclaimed=" + stats.get("reclaimed"));
    }
}
