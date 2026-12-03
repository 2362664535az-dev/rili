package cn.agentflow.core.sandbox;

import cn.agentflow.api.enums.EventType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Protocol-level parser for Claude Code CLI {@code --output-format stream-json --verbose} NDJSON stream.
 * Extracts structured thinking steps, tool calls, tool errors (for Loop Guard), per-turn token usage
 * (for mid-flight budget circuit breaking), and session_id (for --resume).
 */
@Component
@RequiredArgsConstructor
public class ClaudeStreamJsonParser {

    private final ObjectMapper objectMapper;

    @Data
    @Builder
    public static class ParsedLine {
        private String sessionId;
        private String messageId;
        private String model;
        private boolean assistantTurn;
        private boolean finalResult;
        private boolean errorResult;
        private String resultText;
        private long inputTokens;
        private long effectiveBudgetTokens;
        private long outputTokens;
        private int toolUseCount;
        private int toolErrorCount;
        private int toolSuccessCount;
        private BigDecimal costUsd;
        private List<StructuredEvent> events;
    }

    @Data
    @Builder
    public static class StructuredEvent {
        private EventType type;
        private Map<String, Object> payload;
    }

    public ParsedLine parseLine(String rawLine) {
        List<StructuredEvent> events = new ArrayList<>();
        if (rawLine == null || rawLine.isBlank()) {
            return ParsedLine.builder().events(events).build();
        }
        String trimmed = rawLine.trim();
        if (!trimmed.startsWith("{")) {
            events.add(StructuredEvent.builder()
                .type(EventType.SYSTEM)
                .payload(Map.of("message", truncate(trimmed, 800)))
                .build());
            return ParsedLine.builder().events(events).build();
        }

        try {
            JsonNode root = objectMapper.readTree(trimmed);
            String type = root.path("type").asText("");
            String sessionId = root.hasNonNull("session_id") ? root.get("session_id").asText() : null;
            String model = root.hasNonNull("model") ? root.get("model").asText() : null;

            switch (type) {
                case "system" -> {
                    String subtype = root.path("subtype").asText("init");
                    if ("init".equals(subtype)) {
                        Map<String, Object> payload = new LinkedHashMap<>();
                        payload.put("subtype", subtype);
                        if (sessionId != null) payload.put("sessionId", sessionId);
                        if (model != null) payload.put("model", model);
                        payload.put("message", "Claude Code 会话已初始化" + (model != null ? " (" + model + ")" : ""));
                        events.add(StructuredEvent.builder().type(EventType.SYSTEM).payload(payload).build());
                    }
                    return ParsedLine.builder().sessionId(sessionId).model(model).events(events).build();
                }
                case "assistant" -> {
                    int toolUses = 0;
                    JsonNode contentArr = root.path("message").path("content");
                    if (contentArr.isArray()) {
                        for (JsonNode block : contentArr) {
                            String blockType = block.path("type").asText("");
                            if ("thinking".equals(blockType)) {
                                String thinking = block.path("thinking").asText("");
                                if (!thinking.isBlank()) {
                                    events.add(StructuredEvent.builder()
                                        .type(EventType.THINKING)
                                        .payload(Map.of("text", truncate(thinking, 1200)))
                                        .build());
                                }
                            } else if ("text".equals(blockType)) {
                                String text = block.path("text").asText("");
                                if (!text.isBlank()) {
                                    events.add(StructuredEvent.builder()
                                        .type(EventType.THINKING)
                                        .payload(Map.of("text", truncate(text, 1200)))
                                        .build());
                                }
                            } else if ("tool_use".equals(blockType)) {
                                toolUses++;
                                String toolName = block.path("name").asText("unknown_tool");
                                String inputSummary = truncate(block.path("input").toString(), 600);
                                events.add(StructuredEvent.builder()
                                    .type(EventType.TOOL_USE)
                                    .payload(Map.of("tool", toolName, "input", inputSummary))
                                    .build());
                            }
                        }
                    }
                    JsonNode usage = root.path("message").path("usage");
                    String messageId = root.path("message").path("id").asText(null);
                    long rawIn = usage.path("input_tokens").asLong(0L);
                    long cacheCreate = usage.path("cache_creation_input_tokens").asLong(0L);
                    long cacheRead = usage.path("cache_read_input_tokens").asLong(0L);
                    long inTok = rawIn + cacheCreate + cacheRead;
                    long outTok = usage.path("output_tokens").asLong(0L);
                    // Cache reads cost ~1/10th in DeepSeek; weight effective budget accordingly
                    long effectiveBudget = rawIn + cacheCreate + (cacheRead / 10L) + outTok;
                    return ParsedLine.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .model(root.path("message").path("model").asText(model))
                        .assistantTurn(true)
                        .inputTokens(inTok)
                        .effectiveBudgetTokens(effectiveBudget)
                        .outputTokens(outTok)
                        .toolUseCount(toolUses)
                        .events(events)
                        .build();
                }
                case "user" -> {
                    int errCount = 0;
                    int okCount = 0;
                    JsonNode contentArr = root.path("message").path("content");
                    if (contentArr.isArray()) {
                        for (JsonNode block : contentArr) {
                            if ("tool_result".equals(block.path("type").asText(""))) {
                                boolean isErr = block.path("is_error").asBoolean(false);
                                if (isErr) errCount++; else okCount++;
                                String resText = block.path("content").isTextual()
                                    ? block.path("content").asText()
                                    : block.path("content").toString();
                                events.add(StructuredEvent.builder()
                                    .type(EventType.TOOL_RESULT)
                                    .payload(Map.of("isError", isErr, "output", truncate(resText, 800)))
                                    .build());
                            }
                        }
                    }
                    return ParsedLine.builder()
                        .sessionId(sessionId)
                        .toolErrorCount(errCount)
                        .toolSuccessCount(okCount)
                        .events(events)
                        .build();
                }
                case "result" -> {
                    boolean isError = root.path("is_error").asBoolean(false)
                        || root.path("subtype").asText("").startsWith("error");
                    String resultText = root.path("result").asText("");
                    JsonNode usage = root.path("usage");
                    long inTok = usage.path("input_tokens").asLong(0L)
                        + usage.path("cache_read_input_tokens").asLong(0L)
                        + usage.path("cache_creation_input_tokens").asLong(0L);
                    long outTok = usage.path("output_tokens").asLong(0L);
                    BigDecimal cost = root.hasNonNull("total_cost_usd")
                        ? BigDecimal.valueOf(root.get("total_cost_usd").asDouble())
                        : BigDecimal.ZERO;

                    events.add(StructuredEvent.builder()
                        .type(isError ? EventType.ERROR : EventType.STATUS)
                        .payload(Map.of(
                            "subtype", root.path("subtype").asText("success"),
                            "message", truncate(resultText, 1200),
                            "inputTokens", inTok,
                            "outputTokens", outTok,
                            "costUsd", cost
                        ))
                        .build());
                    return ParsedLine.builder()
                        .sessionId(sessionId)
                        .finalResult(true)
                        .errorResult(isError)
                        .resultText(resultText)
                        .inputTokens(inTok)
                        .outputTokens(outTok)
                        .costUsd(cost)
                        .events(events)
                        .build();
                }
                default -> {
                    return ParsedLine.builder().sessionId(sessionId).events(events).build();
                }
            }
        } catch (Exception e) {
            events.add(StructuredEvent.builder()
                .type(EventType.SYSTEM)
                .payload(Map.of("message", truncate(trimmed, 800)))
                .build());
            return ParsedLine.builder().events(events).build();
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...(truncated)";
    }
}
