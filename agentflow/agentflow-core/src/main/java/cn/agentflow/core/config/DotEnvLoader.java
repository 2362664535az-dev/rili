package cn.agentflow.core.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads API credentials from local .env files (supporting both ANTHROPIC_API_KEY and ANTHROPIC_AUTH_TOKEN)
 * without ever printing raw secret values to logs.
 */
@Slf4j
@Component
public class DotEnvLoader {

    private static final List<Path> CANDIDATE_FILES = List.of(
        Path.of("D:/rilixiangmu01/AgentFlow/.env"),
        Path.of("D:/rilixiangmu01/AgentFlow/deploy/.env"),
        Path.of(".env"),
        Path.of("../.env"),
        Path.of("../../.env")
    );

    private final AgentFlowProperties properties;

    public DotEnvLoader(AgentFlowProperties properties) {
        this.properties = properties;
    }

    public Map<String, String> resolveClaudeEnv() {
        Map<String, String> dotEnv = loadDotEnvFile();
        Map<String, String> result = new HashMap<>();

        String baseUrl = firstNonBlank(
            System.getenv("ANTHROPIC_BASE_URL"),
            dotEnv.get("ANTHROPIC_BASE_URL"),
            properties.getClaude().getAnthropicBaseUrl(),
            "https://api.deepseek.com/anthropic"
        );
        String apiKey = firstNonBlank(
            System.getenv("ANTHROPIC_API_KEY"),
            System.getenv("ANTHROPIC_AUTH_TOKEN"),
            dotEnv.get("ANTHROPIC_API_KEY"),
            dotEnv.get("ANTHROPIC_AUTH_TOKEN"),
            properties.getClaude().getAnthropicApiKey(),
            properties.getClaude().getAnthropicAuthToken()
        );
        String model = firstNonBlank(
            System.getenv("ANTHROPIC_MODEL"),
            dotEnv.get("ANTHROPIC_MODEL"),
            properties.getClaude().getModel(),
            "deepseek-chat"
        );
        String smallModel = firstNonBlank(
            System.getenv("ANTHROPIC_SMALL_FAST_MODEL"),
            dotEnv.get("ANTHROPIC_SMALL_FAST_MODEL"),
            properties.getClaude().getSmallFastModel(),
            model
        );

        result.put("ANTHROPIC_BASE_URL", baseUrl);
        if (apiKey != null) {
            result.put("ANTHROPIC_AUTH_TOKEN", apiKey);
            result.put("ANTHROPIC_API_KEY", apiKey);
        }
        result.put("ANTHROPIC_MODEL", model);
        result.put("ANTHROPIC_SMALL_FAST_MODEL", smallModel);
        result.put("API_TIMEOUT_MS", "600000");
        result.put("CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC", "1");
        return result;
    }

    public boolean hasApiKey() {
        Map<String, String> env = resolveClaudeEnv();
        String key = env.get("ANTHROPIC_API_KEY");
        return key != null && !key.isBlank() && !key.contains("your-deepseek-api-key");
    }

    private Map<String, String> loadDotEnvFile() {
        Map<String, String> values = new HashMap<>();
        for (Path candidate : CANDIDATE_FILES) {
            if (Files.isRegularFile(candidate)) {
                try {
                    for (String line : Files.readAllLines(candidate, StandardCharsets.UTF_8)) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                            continue;
                        }
                        int eq = trimmed.indexOf('=');
                        if (eq > 0) {
                            String k = trimmed.substring(0, eq).trim();
                            String v = trimmed.substring(eq + 1).trim();
                            if ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'"))) {
                                v = v.substring(1, v.length() - 1);
                            }
                            values.putIfAbsent(k, v);
                        }
                    }
                    log.debug("[DotEnvLoader] Loaded env keys from {}", candidate.toAbsolutePath());
                } catch (IOException e) {
                    log.warn("[DotEnvLoader] Failed reading {}: {}", candidate, e.getMessage());
                }
            }
        }
        return values;
    }

    private static String firstNonBlank(String... candidates) {
        for (String s : candidates) {
            if (s != null && !s.isBlank()) {
                return s.trim();
            }
        }
        return null;
    }
}
