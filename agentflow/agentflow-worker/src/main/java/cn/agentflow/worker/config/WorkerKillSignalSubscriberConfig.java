package cn.agentflow.worker.config;

import cn.agentflow.core.sandbox.AgentExecutionEngine;
import cn.agentflow.core.service.EventPublisherService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * Listens on Redis Pub/Sub {@code agentflow:control:kill} so cross-process cancellation requests
 * from agentflow-server terminate running containers/processes on remote workers in milliseconds.
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class WorkerKillSignalSubscriberConfig {

    private final AgentExecutionEngine executionEngine;
    private final ObjectMapper objectMapper;

    @Bean
    public RedisMessageListenerContainer workerKillListenerContainer(RedisConnectionFactory factory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        MessageListener listener = (message, pattern) -> {
            String body = new String(message.getBody(), StandardCharsets.UTF_8);
            try {
                JsonNode node = objectMapper.readTree(body);
                long runId = node.path("runId").asLong(-1);
                String containerId = node.path("containerId").asText("");
                if (runId > 0) {
                    log.warn("[WorkerKillSub] Received cross-process KILL signal for runId={}, containerId={}", runId, containerId);
                    executionEngine.stopRun(runId);
                    if (!containerId.isBlank()) {
                        executionEngine.killContainer(containerId);
                    }
                }
            } catch (Exception e) {
                log.warn("[WorkerKillSub] Failed parsing kill signal: {}", e.getMessage());
            }
        };
        container.addMessageListener(listener, new ChannelTopic(EventPublisherService.REDIS_KILL_CHANNEL));
        return container;
    }
}
