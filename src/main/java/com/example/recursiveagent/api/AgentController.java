package com.example.recursiveagent.api;

import com.example.recursiveagent.agent.AgentExecutionService;
import com.example.recursiveagent.api.dto.AgentRunRequest;
import com.example.recursiveagent.api.dto.AgentRunResponse;
import com.example.recursiveagent.api.dto.AgentRunSummary;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/v1/agent/runs")
public class AgentController {

    private final AgentExecutionService executionService;

    public AgentController(AgentExecutionService executionService) {
        this.executionService = executionService;
    }

    /**
     * Starts a new recursive agent run asynchronously and returns 202 Accepted with statusUrl and streamUrl.
     * Used when callers want non-blocking execution and plan to poll GET /{runId} or subscribe via SSE.
     */
    @PostMapping
    public ResponseEntity<AgentRunSummary> startRun(@Valid @RequestBody AgentRunRequest request) {
        AgentRunSummary summary = executionService.startAsync(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .location(URI.create(summary.statusUrl()))
                .body(summary);
    }

    /**
     * Starts and blocks until the recursive agent run finishes, returning the complete run record, checklist, and step trace.
     * Used for synchronous integrations, quick curl tests, and automated end-to-end assertions.
     */
    @PostMapping("/sync")
    public AgentRunResponse runSync(@Valid @RequestBody AgentRunRequest request) {
        return executionService.runSync(request);
    }

    /**
     * Returns the most recent agent runs (newest first, capped at 100).
     * Used by dashboards and monitoring tools to inspect recent run history without unbounded queries.
     */
    @GetMapping
    public List<AgentRunSummary> listRuns(@RequestParam(defaultValue = "20") int limit) {
        return executionService.listRuns(limit);
    }

    /**
     * Fetches the full snapshot of a single agent run, including token metrics, checklist items, and ordered steps.
     * Used by polling clients or post-run inspection after receiving a runId.
     */
    @GetMapping("/{runId}")
    public AgentRunResponse getRun(@PathVariable String runId) {
        return executionService.getRun(runId);
    }

    /**
     * Opens a Server-Sent Events stream emitting 'status', 'step', and 'done' events (replaying prior steps on connect).
     * Used by the web console and streaming clients to observe recursive iterations in real time.
     */
    @GetMapping(path = "/{runId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamRun(@PathVariable String runId) {
        return executionService.streamRun(runId);
    }

    /**
     * Requests cooperative cancellation of a queued or running agent execution.
     * Used to stop long-running or unwanted tasks safely at the next iteration boundary without forcibly killing threads.
     */
    @PostMapping("/{runId}/cancel")
    public AgentRunSummary cancelRun(@PathVariable String runId) {
        return executionService.cancelRun(runId);
    }
}
