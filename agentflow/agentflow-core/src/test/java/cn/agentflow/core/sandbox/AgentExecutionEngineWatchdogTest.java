package cn.agentflow.core.sandbox;

import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.config.DotEnvLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AgentExecutionEngineWatchdogTest {

    @Test
    void silentHangingSubprocessIsTerminatedByWatchdogTimeout(@TempDir Path tempDir) {
        AgentFlowProperties props = new AgentFlowProperties();
        props.getSandbox().setTimeoutSeconds(2);
        DotEnvLoader loader = new DotEnvLoader(props);
        AgentExecutionEngine engine = new AgentExecutionEngine(props, loader);

        boolean isWin = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
        List<String> silentHangCmd = isWin
            ? List.of("powershell", "-NoProfile", "-Command", "Start-Sleep -Seconds 20")
            : List.of("sh", "-c", "sleep 20");

        AgentExecutionEngine.ExecutionRequest req = AgentExecutionEngine.ExecutionRequest.builder()
            .runId(999L)
            .taskId(999L)
            .leaseToken(1L)
            .worktreePath(tempDir)
            .prompt("")
            .build();

        long startMs = System.currentTimeMillis();
        AgentExecutionEngine.ExecutionOutcome outcome = engine.runStreamingProcess(
            "TEST", null, req, silentHangCmd, Map.of(), line -> {}, () -> false
        );
        long elapsedMs = System.currentTimeMillis() - startMs;

        assertTrue(outcome.isCancelled(), "Watchdog should mark silently hung subprocess as cancelled/timed out");
        assertTrue(elapsedMs < 10_000L, "Subprocess should be killed near 2s timeout, actual=" + elapsedMs + "ms");
        assertNotNull(outcome.getErrorMessage());
        assertTrue(outcome.getErrorMessage().contains("超时"), "Error message should mention timeout: " + outcome.getErrorMessage());
    }
}
