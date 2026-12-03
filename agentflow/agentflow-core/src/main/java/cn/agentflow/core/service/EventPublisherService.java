package cn.agentflow.core.service;

import cn.agentflow.api.dto.SseEventPayload;
import cn.agentflow.api.enums.EventType;
import cn.agentflow.core.entity.AfAgentEvent;
import cn.agentflow.core.mapper.AfAgentEventMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Dual-writes every structured event with transaction-safe afterCommit broadcast:
 * 1) Persists to MySQL {@code af_agent_event} (source of truth + SSE Last-Event-ID replay);
 * 2) Publishes to Redis Pub/Sub channel {@code agentflow:events:{projectId}} AFTER DB commit
 *    so clients receiving SSE never read stale uncommitted rows.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EventPublisherService {

    public static final String REDIS_CHANNEL_PREFIX = "agentflow:events:";
    public static final String REDIS_KILL_CHANNEL = "agentflow:control:kill";
    public static final String REDIS_DISPATCH_SIGNAL_CHANNEL = "agentflow:control:dispatch";

    private final AfAgentEventMapper eventMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public SseEventPayload publish(Long projectId, Long taskId, Long runId, Integer seq, EventType type, Map<String, Object> payload) {
        try {
            String payloadJson = objectMapper.writeValueAsString(payload);
            AfAgentEvent entity = AfAgentEvent.builder()
                .projectId(projectId)
                .taskId(taskId)
                .runId(runId)
                .seq(seq == null ? 0 : seq)
                .eventType(type.name())
                .payloadJson(payloadJson)
                .createdAt(LocalDateTime.now())
                .build();
            eventMapper.insert(entity);

            SseEventPayload ssePayload = SseEventPayload.builder()
                .id(entity.getId())
                .projectId(projectId)
                .taskId(taskId)
                .runId(runId)
                .seq(entity.getSeq())
                .eventType(type.name())
                .payload(payload)
                .createdAt(entity.getCreatedAt())
                .build();

            String serialized = objectMapper.writeValueAsString(ssePayload);
            Runnable sendTask = () -> {
                try {
                    redisTemplate.convertAndSend(REDIS_CHANNEL_PREFIX + projectId, serialized);
                } catch (Exception ex) {
                    log.warn("[EventPublisher] Redis publish failed projectId={}: {}", projectId, ex.getMessage());
                }
            };

            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        sendTask.run();
                    }
                });
            } else {
                sendTask.run();
            }
            return ssePayload;
        } catch (Exception e) {
            log.warn("[EventPublisher] Failed publishing event type={} runId={}: {}", type, runId, e.getMessage());
            return null;
        }
    }

    /**
     * Broadcasts a cross-process kill signal to all Worker nodes so the worker holding {@code runId}
     * immediately terminates its Docker container / child process in milliseconds.
     */
    public void publishKillSignal(Long runId, String containerId) {
        try {
            String msg = objectMapper.writeValueAsString(Map.of(
                "runId", runId,
                "containerId", containerId == null ? "" : containerId,
                "ts", System.currentTimeMillis()
            ));
            redisTemplate.convertAndSend(REDIS_KILL_CHANNEL, msg);
            log.info("[EventPublisher] Broadcasted cross-process KILL signal for runId={}", runId);
        } catch (Exception e) {
            log.warn("[EventPublisher] Failed broadcasting kill signal runId={}: {}", runId, e.getMessage());
        }
    }

    /**
     * Signals the Disjob Supervisor (agentflow-server) to immediately trigger coding dispatch
     * instead of waiting for the fallback cron scan.
     */
    public void publishDispatchSignal(Long runId) {
        Runnable sendTask = () -> {
            try {
                redisTemplate.convertAndSend(REDIS_DISPATCH_SIGNAL_CHANNEL, String.valueOf(runId));
            } catch (Exception e) {
                log.debug("[EventPublisher] Failed publishing dispatch signal: {}", e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sendTask.run();
                }
            });
        } else {
            sendTask.run();
        }
    }
}
