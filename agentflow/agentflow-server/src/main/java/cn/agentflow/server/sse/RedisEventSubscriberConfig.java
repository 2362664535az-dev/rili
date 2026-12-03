package cn.agentflow.server.sse;

import cn.agentflow.core.service.EventPublisherService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class RedisEventSubscriberConfig {

    private final SseBrokerService sseBrokerService;

    @Bean
    public RedisMessageListenerContainer agentFlowRedisListenerContainer(RedisConnectionFactory factory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        MessageListener listener = (message, pattern) -> {
            String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
            String body = new String(message.getBody(), StandardCharsets.UTF_8);
            try {
                String idPart = channel.substring(EventPublisherService.REDIS_CHANNEL_PREFIX.length());
                Long projectId = Long.parseLong(idPart);
                sseBrokerService.broadcastJson(projectId, body);
            } catch (Exception e) {
                log.warn("[RedisSub] Invalid channel {}: {}", channel, e.getMessage());
            }
        };
        container.addMessageListener(listener, new PatternTopic(EventPublisherService.REDIS_CHANNEL_PREFIX + "*"));
        return container;
    }
}
