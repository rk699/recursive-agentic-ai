package com.example.recursiveagent.agent;

import com.example.recursiveagent.api.dto.AgentStepResponse;
import com.example.recursiveagent.domain.AgentRunStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
public class AgentEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(AgentEventPublisher.class);
    private final Map<String, CopyOnWriteArrayList<SseEmitter>> emittersByRun = new ConcurrentHashMap<>();

    /**
     * Registers a new SseEmitter for a runId with cleanup callbacks on completion, timeout, and error.
     * Used by GET /api/v1/agent/runs/{runId}/stream so browsers and CLI clients receive live step updates without polling.
     */
    public SseEmitter register(String runId, long timeoutMs) {
        SseEmitter emitter = new SseEmitter(timeoutMs);
        emittersByRun.computeIfAbsent(runId, k -> new CopyOnWriteArrayList<>()).add(emitter);
        Runnable remove = () -> removeEmitter(runId, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        return emitter;
    }

    /**
     * Broadcasts a lifecycle status change event (status, iteration, message) to all subscribers watching a run.
     * Used to keep UI badges and stream listeners synchronized as runs transition between QUEUED, RUNNING, VERIFYING, and terminal states.
     */
    public void publishStatus(String runId, AgentRunStatus status, int iteration, String message) {
        send(runId, "status", Map.of(
                "runId", runId,
                "status", status.name(),
                "iteration", iteration,
                "message", message == null ? "" : message
        ));
    }

    /**
     * Broadcasts a newly persisted AgentStepResponse DTO to all active SSE subscribers for the run.
     * Used so clients see each PLAN, ACT, OBSERVE, VERIFY, REFLECT, COMPLETE, or ERROR step in real time.
     */
    public void publishStep(String runId, AgentStepResponse step) {
        send(runId, "step", step);
    }

    /**
     * Emits the final 'done' event containing terminal status and answer/error, then closes and removes all emitters for the run.
     * Used to cleanly release HTTP streaming connections and prevent memory leaks after a run completes.
     */
    public void publishDone(String runId, AgentRunStatus status, String finalAnswer, String errorMessage) {
        send(runId, "done", Map.of(
                "runId", runId,
                "status", status.name(),
                "finalAnswer", finalAnswer == null ? "" : finalAnswer,
                "errorMessage", errorMessage == null ? "" : errorMessage
        ));
        CopyOnWriteArrayList<SseEmitter> list = emittersByRun.remove(runId);
        if (list != null) {
            for (SseEmitter emitter : list) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // Client already disconnected
                }
            }
        }
    }

    /**
     * Sends a named SSE event directly to a single emitter, ignoring disconnect exceptions.
     * Used during initial stream connection to replay prior status/steps before live events arrive.
     */
    public void sendEvent(SseEmitter emitter, String eventName, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(payload));
        } catch (IOException | IllegalStateException e) {
            log.debug("Failed sending SSE event '{}' (client likely disconnected): {}", eventName, e.getMessage());
        }
    }

    /**
     * Fans out a named event to every live emitter registered for runId and prunes any disconnected emitters.
     * Used internally by publishStatus, publishStep, and publishDone so one broken client never disrupts others.
     */
    private void send(String runId, String eventName, Object payload) {
        List<SseEmitter> emitters = emittersByRun.get(runId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(payload));
            } catch (IOException | IllegalStateException e) {
                removeEmitter(runId, emitter);
            }
        }
    }

    /**
     * Removes a single emitter from the run's subscriber list and deletes the map entry when empty.
     * Used on disconnects, errors, and timeouts to prevent unbounded memory growth.
     */
    private void removeEmitter(String runId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByRun.get(runId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emittersByRun.remove(runId, list);
            }
        }
    }
}
