package cn.agentflow.server.controller;

import cn.agentflow.server.sse.SseBrokerService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SseController {

    private final SseBrokerService sseBrokerService;

    @GetMapping(value = "/projects/{projectId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribeProjectEvents(
        @PathVariable Long projectId,
        @RequestHeader(value = "Last-Event-ID", required = false) Long headerLastEventId,
        @RequestParam(value = "lastEventId", required = false) Long queryLastEventId
    ) {
        Long lastId = headerLastEventId != null ? headerLastEventId : queryLastEventId;
        return sseBrokerService.subscribe(projectId, lastId);
    }
}
