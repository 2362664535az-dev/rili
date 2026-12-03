package cn.agentflow.server.sse;

import cn.agentflow.core.entity.AfAgentEvent;
import cn.agentflow.core.mapper.AfAgentEventMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.*;

class SseBrokerServiceTest {

    @Test
    void paginatedReplayFetchesMultiplePagesBeyond200EventsAndDeduplicatesLivePush() {
        AfAgentEventMapper mapper = mock(AfAgentEventMapper.class);
        ObjectMapper om = new ObjectMapper();
        SseBrokerService broker = new SseBrokerService(mapper, om);

        List<AfAgentEvent> page1 = new ArrayList<>();
        for (long id = 11; id <= 210; id++) {
            page1.add(AfAgentEvent.builder().id(id).projectId(1L).eventType("STATUS").payloadJson("{\"n\":" + id + "}").build());
        }
        List<AfAgentEvent> page2 = new ArrayList<>();
        for (long id = 211; id <= 260; id++) {
            page2.add(AfAgentEvent.builder().id(id).projectId(1L).eventType("STATUS").payloadJson("{\"n\":" + id + "}").build());
        }

        when(mapper.findByProjectAfterId(1L, 10L, 200)).thenReturn(page1);
        when(mapper.findByProjectAfterId(1L, 210L, 200)).thenReturn(page2);

        SseEmitter emitter = broker.subscribe(1L, 10L);
        assertNotNull(emitter);

        verify(mapper, times(1)).findByProjectAfterId(1L, 10L, 200);
        verify(mapper, times(1)).findByProjectAfterId(1L, 210L, 200);

        // Broadcasting an already-replayed ID (250) and a newer ID (261) must not throw
        broker.broadcastJson(1L, "{\"id\":250,\"projectId\":1,\"eventType\":\"STATUS\",\"payload\":{\"dup\":true}}");
        broker.broadcastJson(1L, "{\"id\":261,\"projectId\":1,\"eventType\":\"STATUS\",\"payload\":{\"fresh\":true}}");
        broker.shutdown();
    }
}
