package cn.agentflow.server.sse;

import cn.agentflow.api.dto.SseEventPayload;
import cn.agentflow.core.entity.AfAgentEvent;
import cn.agentflow.core.mapper.AfAgentEventMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Project-scoped SSE hub with:
 * 1) Paginated Last-Event-ID replay from MySQL {@code af_agent_event} (handles >200 missed events cleanly);
 * 2) Per-connection replay buffer + monotonic {@code lastSentId} watermark so live events arriving during
 *    replay never cause cursor gaps, duplicates, or out-of-order delivery;
 * 3) Periodic heartbeat comments to prevent proxy/browser timeouts.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SseBrokerService {

    private static final int REPLAY_PAGE_SIZE = 200;
    private static final int MAX_REPLAY_EVENTS = 5000;

    private final AfAgentEventMapper eventMapper;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<EmitterSession>> projectSessions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "af-sse-heartbeat");
        t.setDaemon(true);
        return t;
    });

    {
        heartbeatExecutor.scheduleAtFixedRate(this::sendHeartbeats, 25, 25, TimeUnit.SECONDS);
    }

    public SseEmitter subscribe(Long projectId, Long lastEventId) {
        SseEmitter emitter = new SseEmitter(0L);
        boolean needReplay = lastEventId != null && lastEventId > 0;
        EmitterSession session = new EmitterSession(emitter, needReplay ? lastEventId : 0L, needReplay);

        CopyOnWriteArrayList<EmitterSession> list = projectSessions.computeIfAbsent(projectId, k -> new CopyOnWriteArrayList<>());
        list.add(session);

        Runnable cleanup = () -> list.remove(session);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        try {
            emitter.send(SseEmitter.event().name("connected").data(Map.of("projectId", projectId, "status", "CONNECTED")));
            if (needReplay) {
                long cursor = lastEventId;
                int totalReplayed = 0;
                while (totalReplayed < MAX_REPLAY_EVENTS) {
                    List<AfAgentEvent> page = eventMapper.findByProjectAfterId(projectId, cursor, REPLAY_PAGE_SIZE);
                    if (page == null || page.isEmpty()) {
                        break;
                    }
                    for (AfAgentEvent ev : page) {
                        session.sendIfNewer(toPayload(ev));
                        cursor = Math.max(cursor, ev.getId());
                        totalReplayed++;
                    }
                    if (page.size() < REPLAY_PAGE_SIZE) {
                        break;
                    }
                }
                // Drain any live events buffered during replay in strict ID order and transition to direct live push
                session.finishReplayAndDrain();
            }
        } catch (IOException e) {
            list.remove(session);
        }
        return emitter;
    }

    public void broadcastJson(Long projectId, String serializedPayload) {
        CopyOnWriteArrayList<EmitterSession> list = projectSessions.get(projectId);
        if (list == null || list.isEmpty()) {
            return;
        }
        try {
            SseEventPayload payload = objectMapper.readValue(serializedPayload, SseEventPayload.class);
            for (EmitterSession session : list) {
                try {
                    session.deliverLive(payload);
                } catch (Exception ex) {
                    list.remove(session);
                }
            }
        } catch (Exception e) {
            log.warn("[SseBroker] Failed broadcasting event to projectId={}: {}", projectId, e.getMessage());
        }
    }

    private void sendHeartbeats() {
        for (CopyOnWriteArrayList<EmitterSession> list : projectSessions.values()) {
            for (EmitterSession session : list) {
                try {
                    session.sendHeartbeat();
                } catch (Exception ex) {
                    list.remove(session);
                }
            }
        }
    }

    private SseEventPayload toPayload(AfAgentEvent ev) {
        Map<String, Object> map = Map.of();
        try {
            map = objectMapper.readValue(ev.getPayloadJson(), new TypeReference<>() {});
        } catch (Exception ignored) {
        }
        return SseEventPayload.builder()
            .id(ev.getId())
            .projectId(ev.getProjectId())
            .taskId(ev.getTaskId())
            .runId(ev.getRunId())
            .seq(ev.getSeq())
            .eventType(ev.getEventType())
            .payload(map)
            .createdAt(ev.getCreatedAt())
            .build();
    }

    @PreDestroy
    public void shutdown() {
        heartbeatExecutor.shutdownNow();
    }

    static final class EmitterSession {
        private final SseEmitter emitter;
        private final AtomicLong lastSentId;
        private final AtomicBoolean replaying;
        private final ConcurrentLinkedQueue<SseEventPayload> buffer = new ConcurrentLinkedQueue<>();

        EmitterSession(SseEmitter emitter, long initialLastEventId, boolean replaying) {
            this.emitter = emitter;
            this.lastSentId = new AtomicLong(initialLastEventId);
            this.replaying = new AtomicBoolean(replaying);
        }

        synchronized void sendIfNewer(SseEventPayload payload) throws IOException {
            if (payload == null) return;
            long id = payload.getId() == null ? 0L : payload.getId();
            if (id > 0 && id <= lastSentId.get()) {
                return;
            }
            emitter.send(SseEmitter.event()
                .id(String.valueOf(id))
                .name(payload.getEventType())
                .data(payload));
            if (id > lastSentId.get()) {
                lastSentId.set(id);
            }
        }

        void deliverLive(SseEventPayload payload) throws IOException {
            if (replaying.get()) {
                if (buffer.size() < 2000) {
                    buffer.add(payload);
                }
                return;
            }
            sendIfNewer(payload);
        }

        synchronized void finishReplayAndDrain() throws IOException {
            List<SseEventPayload> pending = new ArrayList<>();
            SseEventPayload item;
            while ((item = buffer.poll()) != null) {
                pending.add(item);
            }
            pending.sort(Comparator.comparingLong(p -> p.getId() == null ? 0L : p.getId()));
            for (SseEventPayload p : pending) {
                sendIfNewer(p);
            }
            replaying.set(false);
            // Drain any stragglers queued right before replaying flipped to false
            while ((item = buffer.poll()) != null) {
                sendIfNewer(item);
            }
        }

        synchronized void sendHeartbeat() throws IOException {
            emitter.send(SseEmitter.event().comment("heartbeat"));
        }
    }
}
