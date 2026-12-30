package com.example.recursiveagent.agent;

import com.example.recursiveagent.api.ResourceNotFoundException;
import com.example.recursiveagent.api.dto.AgentRunRequest;
import com.example.recursiveagent.api.dto.AgentRunResponse;
import com.example.recursiveagent.api.dto.AgentRunSummary;
import com.example.recursiveagent.api.dto.AgentStepResponse;
import com.example.recursiveagent.api.dto.AgentTaskItemResponse;
import com.example.recursiveagent.config.AgentProperties;
import com.example.recursiveagent.domain.AgentRun;
import com.example.recursiveagent.domain.AgentRunStatus;
import com.example.recursiveagent.domain.AgentStep;
import com.example.recursiveagent.repository.AgentRunRepository;
import com.example.recursiveagent.repository.AgentStepRepository;
import com.example.recursiveagent.repository.AgentTaskItemRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;

@Service
public class AgentExecutionService {

    private final AgentRunRepository runRepository;
    private final AgentStepRepository stepRepository;
    private final AgentTaskItemRepository taskItemRepository;
    private final RecursiveAgentOrchestrator orchestrator;
    private final AgentRunControlRegistry controlRegistry;
    private final AgentEventPublisher eventPublisher;
    private final AgentProperties properties;
    private final Executor agentExecutor;

    public AgentExecutionService(AgentRunRepository runRepository,
                                 AgentStepRepository stepRepository,
                                 AgentTaskItemRepository taskItemRepository,
                                 RecursiveAgentOrchestrator orchestrator,
                                 AgentRunControlRegistry controlRegistry,
                                 AgentEventPublisher eventPublisher,
                                 AgentProperties properties,
                                 @Qualifier("agentExecutor") Executor agentExecutor) {
        this.runRepository = runRepository;
        this.stepRepository = stepRepository;
        this.taskItemRepository = taskItemRepository;
        this.orchestrator = orchestrator;
        this.controlRegistry = controlRegistry;
        this.eventPublisher = eventPublisher;
        this.properties = properties;
        this.agentExecutor = agentExecutor;
    }

    /**
     * Persists a new QUEUED AgentRun and dispatches orchestration asynchronously on agentExecutor.
     * Used by POST /api/v1/agent/runs so long-running recursive tasks return 202 Accepted immediately without holding an HTTP thread.
     */
    public AgentRunSummary startAsync(AgentRunRequest request) {
        AgentRun run = createRun(request);
        String runId = run.getId();
        agentExecutor.execute(() -> orchestrator.execute(runId));
        return AgentRunSummary.from(run);
    }

    /**
     * Persists a new AgentRun, executes the recursive loop on the caller thread, and returns the full trace once complete.
     * Used by POST /api/v1/agent/runs/sync for simple blocking API calls and integration testing.
     */
    public AgentRunResponse runSync(AgentRunRequest request) {
        AgentRun run = createRun(request);
        orchestrator.execute(run.getId());
        return getRun(run.getId());
    }

    /**
     * Lists recent agent runs newest-first with limit clamped to 1..100.
     * Used by GET /api/v1/agent/runs and the UI sidebar to browse execution history safely.
     */
    public List<AgentRunSummary> listRuns(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        return runRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, safeLimit)).stream()
                .map(AgentRunSummary::from)
                .toList();
    }

    /**
     * Loads a run together with its ordered steps and checklist items, throwing ResourceNotFoundException if missing.
     * Used by GET /api/v1/agent/runs/{runId} and runSync to return a complete, client-ready snapshot.
     */
    public AgentRunResponse getRun(String runId) {
        AgentRun run = runRepository.findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Agent run not found: " + runId));
        List<AgentStepResponse> steps = stepRepository.findByRunIdOrderByIdAsc(runId).stream()
                .map(AgentStepResponse::from)
                .toList();
        List<AgentTaskItemResponse> checklist = taskItemRepository.findByRunIdOrderByIdAsc(runId).stream()
                .map(AgentTaskItemResponse::from)
                .toList();
        return AgentRunResponse.from(run, steps, checklist);
    }

    /**
     * Cooperatively cancels an active run via AgentRunControlRegistry, or marks a queued run CANCELLED immediately.
     * Used by POST /api/v1/agent/runs/{runId}/cancel so users can stop runaway or unwanted runs safely.
     */
    public AgentRunSummary cancelRun(String runId) {
        AgentRun run = runRepository.findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Agent run not found: " + runId));
        if (run.getStatus().isTerminal()) {
            return AgentRunSummary.from(run);
        }
        boolean signalled = controlRegistry.requestCancel(runId);
        if (!signalled) {
            // Still queued before worker thread started; mark cancelled directly.
            run.setStatus(AgentRunStatus.CANCELLED);
            run.setErrorMessage("Cancelled before execution started");
            runRepository.save(run);
            eventPublisher.publishDone(runId, AgentRunStatus.CANCELLED, null, run.getErrorMessage());
        }
        return AgentRunSummary.from(run);
    }

    /**
     * Registers an SSE emitter, replays current status and already-persisted steps, and closes immediately if already terminal.
     * Used by GET /api/v1/agent/runs/{runId}/stream so late-connecting clients never miss earlier steps.
     */
    public SseEmitter streamRun(String runId) {
        AgentRun run = runRepository.findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Agent run not found: " + runId));

        long timeoutMs = (run.getMaxDurationSeconds() + 30L) * 1000L;
        SseEmitter emitter = eventPublisher.register(runId, timeoutMs);

        // Replay existing state and steps so late subscribers never miss events
        eventPublisher.sendEvent(emitter, "status", Map.of(
                "runId", run.getId(),
                "status", run.getStatus().name(),
                "iteration", run.getIterationCount(),
                "message", "Connected to run stream"
        ));
        List<AgentStep> existingSteps = stepRepository.findByRunIdOrderByIdAsc(runId);
        for (AgentStep step : existingSteps) {
            eventPublisher.sendEvent(emitter, "step", AgentStepResponse.from(step));
        }
        if (run.getStatus().isTerminal()) {
            eventPublisher.sendEvent(emitter, "done", Map.of(
                    "runId", run.getId(),
                    "status", run.getStatus().name(),
                    "finalAnswer", run.getFinalAnswer() == null ? "" : run.getFinalAnswer(),
                    "errorMessage", run.getErrorMessage() == null ? "" : run.getErrorMessage()
            ));
            emitter.complete();
        }
        return emitter;
    }

    /**
     * Applies server defaults and hard caps (e.g. hardMaxIterations) and persists a new QUEUED AgentRun entity.
     * Used by both startAsync and runSync so all runs share consistent validation, budgeting, and initial DB state.
     */
    private AgentRun createRun(AgentRunRequest request) {
        AgentProperties.Defaults defaults = properties.getDefaults();
        int requestedMaxIterations = request.maxIterations() != null
                ? request.maxIterations()
                : defaults.getMaxIterations();
        int effectiveMaxIterations = Math.min(requestedMaxIterations, defaults.getHardMaxIterations());
        int maxTokens = request.maxTotalTokens() != null
                ? request.maxTotalTokens()
                : defaults.getMaxTotalTokens();
        int maxDuration = request.maxDurationSeconds() != null
                ? request.maxDurationSeconds()
                : defaults.getMaxDurationSeconds();
        boolean verify = request.verifyCompletion() != null
                ? request.verifyCompletion()
                : defaults.isVerifyCompletion();
        String thinkMode = (request.thinkMode() != null && !request.thinkMode().isBlank())
                ? request.thinkMode().trim()
                : defaults.getThinkMode();

        AgentRun run = new AgentRun();
        run.setId(UUID.randomUUID().toString());
        run.setGoal(request.goal().trim());
        run.setAcceptanceCriteria(request.acceptanceCriteria() == null ? null : request.acceptanceCriteria().trim());
        run.setStatus(AgentRunStatus.QUEUED);
        run.setIterationCount(0);
        run.setVerificationAttempts(0);
        run.setMaxIterations(effectiveMaxIterations);
        run.setMaxTotalTokens(maxTokens);
        run.setMaxDurationSeconds(maxDuration);
        run.setVerifyCompletion(verify);
        run.setThinkMode(thinkMode);
        if (request.model() != null && !request.model().isBlank()) {
            run.setModelName(request.model().trim());
        }
        return runRepository.save(run);
    }
}
