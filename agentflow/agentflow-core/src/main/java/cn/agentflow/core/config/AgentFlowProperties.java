package cn.agentflow.core.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "agentflow")
public class AgentFlowProperties {

    /**
     * Execution mode: AUTO (Docker if available else LOCAL_CLAUDE), DOCKER, LOCAL_CLAUDE, MOCK
     */
    private String executionMode = "AUTO";

    private String worktreeRoot = "D:/rilixiangmu01/workspaces";

    private Sandbox sandbox = new Sandbox();
    private Claude claude = new Claude();
    private Lease lease = new Lease();
    private RateLimit rateLimit = new RateLimit();
    private Guard guard = new Guard();
    private Auth auth = new Auth();
    private Disjob disjob = new Disjob();

    @Data
    public static class Sandbox {
        private String defaultImage = "agentflow-sandbox:latest";
        private String cpus = "2";
        private String memory = "2g";
        private int pidsLimit = 256;
        private int timeoutSeconds = 600;
    }

    @Data
    public static class Claude {
        private String anthropicBaseUrl = "https://api.deepseek.com/anthropic";
        private String anthropicAuthToken = "";
        private String anthropicApiKey = "";
        private String model = "deepseek-chat";
        private String smallFastModel = "deepseek-chat";
    }

    @Data
    public static class Lease {
        private int durationSeconds = 60;
        private int renewIntervalSeconds = 20;
    }

    @Data
    public static class RateLimit {
        private int rpmPerProject = 120;
        private int concurrencySlotTtlSeconds = 720;
    }

    @Data
    public static class Guard {
        /** Max total tool calls allowed in a single Run before loop-guard circuit breaker trips */
        private int maxToolCalls = 40;
        /** Max consecutive tool_result errors before loop-guard circuit breaker trips */
        private int maxConsecutiveToolErrors = 5;
        /** Base backoff seconds for Poison Pill exponential retry (base * 3^(attempt-1)) */
        private int retryBaseBackoffSeconds = 10;
    }

    @Data
    public static class Auth {
        private String jwtSecret = "AgentFlow-Lab-2026-HS256-Secret-Key-Change-In-Prod";
        private long tokenExpireHours = 24;
    }

    @Data
    public static class Disjob {
        private long reconciliationJobId = 2001000000000000001L;
        private long codingDispatchJobId = 2001000000000000002L;
    }
}
