package cn.agentflow.server.disjob;

import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.service.EventPublisherService;
import cn.ponfee.disjob.supervisor.component.JobManager;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Event-driven bridge to Disjob Supervisor:
 * Listens on Redis {@code agentflow:control:dispatch} and coalesces burst signals within 250ms
 * into a single {@link JobManager#manualTriggerJob(long)} call, eliminating high-frequency idle DB polling
 * while achieving sub-second dispatch latency.
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class DisjobEventDrivenTriggerBridge {

    private final JobManager jobManager;
    private final AgentFlowProperties properties;

    private final AtomicBoolean pending = new AtomicBoolean(false);
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "af-disjob-trigger-coalescer");
        t.setDaemon(true);
        return t;
    });

    public void requestImmediateCodingDispatch() {
        if (pending.compareAndSet(false, true)) {
            scheduler.schedule(() -> {
                pending.set(false);
                try {
                    long jobId = properties.getDisjob().getCodingDispatchJobId();
                    jobManager.manualTriggerJob(jobId);
                    log.info("[DisjobTriggerBridge] Event-driven manualTriggerJob({}) fired!", jobId);
                } catch (Exception e) {
                    log.warn("[DisjobTriggerBridge] manualTriggerJob failed (fallback cron will pick up): {}", e.getMessage());
                }
            }, 250, TimeUnit.MILLISECONDS);
        }
    }

    @Bean
    public RedisMessageListenerContainer disjobDispatchSignalContainer(RedisConnectionFactory factory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        MessageListener listener = (message, pattern) -> requestImmediateCodingDispatch();
        container.addMessageListener(listener, new ChannelTopic(EventPublisherService.REDIS_DISPATCH_SIGNAL_CHANNEL));
        return container;
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }
}
