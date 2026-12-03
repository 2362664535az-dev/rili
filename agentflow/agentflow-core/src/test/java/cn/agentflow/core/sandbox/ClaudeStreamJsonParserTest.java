package cn.agentflow.core.sandbox;

import cn.agentflow.api.enums.EventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClaudeStreamJsonParserTest {

    private final ClaudeStreamJsonParser parser = new ClaudeStreamJsonParser(new ObjectMapper());

    @Test
    void parsesSystemInitAndResultUsage() {
        String initLine = "{\"type\":\"system\",\"subtype\":\"init\",\"session_id\":\"sess-abc-123\",\"model\":\"deepseek-chat\"}";
        ClaudeStreamJsonParser.ParsedLine init = parser.parseLine(initLine);
        assertThat(init.getSessionId()).isEqualTo("sess-abc-123");
        assertThat(init.getModel()).isEqualTo("deepseek-chat");
        assertThat(init.getEvents()).hasSize(1);
        assertThat(init.getEvents().get(0).getType()).isEqualTo(EventType.SYSTEM);

        String toolLine = "{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"tool_use\",\"name\":\"Edit\",\"input\":{\"file_path\":\"src/metrics.py\"}}],\"usage\":{\"input_tokens\":500,\"cache_read_input_tokens\":1000,\"output_tokens\":200}}}";
        ClaudeStreamJsonParser.ParsedLine tool = parser.parseLine(toolLine);
        assertThat(tool.isAssistantTurn()).isTrue();
        assertThat(tool.getToolUseCount()).isEqualTo(1);
        assertThat(tool.getInputTokens()).isEqualTo(1500L);
        assertThat(tool.getOutputTokens()).isEqualTo(200L);
        assertThat(tool.getEvents()).hasSize(1);
        assertThat(tool.getEvents().get(0).getType()).isEqualTo(EventType.TOOL_USE);

        String errToolRes = "{\"type\":\"user\",\"message\":{\"content\":[{\"type\":\"tool_result\",\"is_error\":true,\"content\":\"SyntaxError\"}]}}";
        ClaudeStreamJsonParser.ParsedLine errLine = parser.parseLine(errToolRes);
        assertThat(errLine.getToolErrorCount()).isEqualTo(1);

        String resultLine = "{\"type\":\"result\",\"subtype\":\"success\",\"session_id\":\"sess-abc-123\",\"is_error\":false,\"result\":\"All tests passed\",\"total_cost_usd\":0.0123,\"usage\":{\"input_tokens\":1200,\"output_tokens\":450}}";
        ClaudeStreamJsonParser.ParsedLine res = parser.parseLine(resultLine);
        assertThat(res.isFinalResult()).isTrue();
        assertThat(res.isErrorResult()).isFalse();
        assertThat(res.getInputTokens()).isEqualTo(1200L);
        assertThat(res.getOutputTokens()).isEqualTo(450L);
        assertThat(res.getResultText()).isEqualTo("All tests passed");
    }
}
