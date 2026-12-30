package com.example.recursiveagent.agent;

import com.example.recursiveagent.api.dto.AgentStepResponse;
import com.example.recursiveagent.config.AgentProperties;
import com.example.recursiveagent.domain.AgentRun;
import com.example.recursiveagent.domain.AgentRunStatus;
import com.example.recursiveagent.domain.AgentStep;
import com.example.recursiveagent.domain.AgentStepPhase;
import com.example.recursiveagent.domain.AgentTaskItem;
import com.example.recursiveagent.repository.AgentRunRepository;
import com.example.recursiveagent.repository.AgentStepRepository;
import com.example.recursiveagent.repository.AgentTaskItemRepository;
import com.example.recursiveagent.tool.TaskChecklistTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

@Service
public class RecursiveAgentOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(RecursiveAgentOrchestrator.class);
    private static final String MDC_RUN_ID = "runId";
    private static final String MDC_ITERATION = "iteration";

    private final ChatModel chatModel;
    private final ToolCallingManager toolCallingManager;
    private final AgentToolRegistry toolRegistry;
    private final GoalVerifier goalVerifier;
    private final AgentRunRepository runRepository;
    private final AgentStepRepository stepRepository;
    private final AgentTaskItemRepository taskItemRepository;
    private final AgentEventPublisher eventPublisher;
    private final AgentRunControlRegistry controlRegistry;
    private final AgentProperties properties;
    private final String configuredModel;

    public RecursiveAgentOrchestrator(ChatModel chatModel,
                                      ToolCallingManager toolCallingManager,
                                      AgentToolRegistry toolRegistry,
                                      GoalVerifier goalVerifier,
                                      AgentRunRepository runRepository,
                                      AgentStepRepository stepRepository,
                                      AgentTaskItemRepository taskItemRepository,
                                      AgentEventPublisher eventPublisher,
                                      AgentRunControlRegistry controlRegistry,
                                      AgentProperties properties,
                                      @Value("${spring.ai.ollama.chat.options.model:${spring.ai.ollama.chat.model:llama3.2:latest}}")
                                      String configuredModel) {
        this.chatModel = chatModel;
        this.toolCallingManager = toolCallingManager;
        this.toolRegistry = toolRegistry;
        this.goalVerifier = goalVerifier;
        this.runRepository = runRepository;
        this.stepRepository = stepRepository;
        this.taskItemRepository = taskItemRepository;
        this.eventPublisher = eventPublisher;
        this.controlRegistry = controlRegistry;
        this.properties = properties;
        this.configuredModel = configuredModel;
    }

    /**
     * Runs the full recursive Plan -> Act -> Observe -> Reflect -> Verify loop for a persisted AgentRun until completed or stopped by a guardrail.
     * Used instead of an opaque internal tool loop so every step is budgeted, cancellable, persisted, loop-guarded, and streamed live via SSE.
     */
    public AgentRun execute(String runId) {
        AgentRun run = runRepository.findById(runId)
                .orElseThrow(() -> new IllegalArgumentException("AgentRun not found: " + runId));

        AtomicBoolean cancelled = controlRegistry.register(runId);
        String previousRunId = MDC.get(MDC_RUN_ID);
        String previousIteration = MDC.get(MDC_ITERATION);
        MDC.put(MDC_RUN_ID, runId);

        Instant deadline = Instant.now().plus(Duration.ofSeconds(run.getMaxDurationSeconds()));
        AgentProperties.Defaults defaults = properties.getDefaults();
        LoopDetector loopDetector = new LoopDetector(defaults.getMaxConsecutiveIdenticalCalls());
        List<Message> conversation = buildInitialConversation(run);
        List<String> toolEvidence = new ArrayList<>();
        String latestDraftAnswer = null;

        try {
            String activeModel = (run.getModelName() != null && !run.getModelName().isBlank())
                    ? run.getModelName().trim()
                    : resolveModelName();
            run.setStatus(AgentRunStatus.RUNNING);
            run.setModelName(activeModel);
            runRepository.save(run);
            eventPublisher.publishStatus(runId, AgentRunStatus.RUNNING, 0,
                    "Agent run started with model " + activeModel);

            recordStep(run, 0, AgentStepPhase.PLAN, null, null, null, null,
                    "Initialized recursive agent loop with tools: " + String.join(", ", toolRegistry.getToolNames()),
                    0, 0, 0L);

            while (true) {
                if (cancelled.get()) {
                    return finalizeRun(run, AgentRunStatus.CANCELLED, latestDraftAnswer,
                            "Cancelled by user request", run.getIterationCount());
                }
                if (Instant.now().isAfter(deadline)) {
                    return finalizeRun(run, AgentRunStatus.TIMED_OUT, latestDraftAnswer,
                            "Exceeded max duration of " + run.getMaxDurationSeconds() + "s", run.getIterationCount());
                }
                if (run.getTotalTokens() >= run.getMaxTotalTokens()) {
                    return finalizeRun(run, AgentRunStatus.BUDGET_EXCEEDED, latestDraftAnswer,
                            "Exceeded token budget (" + run.getTotalTokens() + "/" + run.getMaxTotalTokens() + ")",
                            run.getIterationCount());
                }
                if (run.getIterationCount() >= run.getMaxIterations()) {
                    return finalizeRun(run, AgentRunStatus.MAX_ITERATIONS_REACHED, latestDraftAnswer,
                            "Reached max iterations (" + run.getMaxIterations() + ") before task verification completed",
                            run.getIterationCount());
                }

                int iteration = run.getIterationCount() + 1;
                run.setIterationCount(iteration);
                MDC.put(MDC_ITERATION, String.valueOf(iteration));
                runRepository.save(run);

                List<Message> window = compactConversation(conversation, defaults.getMaxContextMessages());
                OllamaChatOptions options = buildChatOptions(run, activeModel);
                Prompt prompt = new Prompt(window, options);

                long stepStart = System.currentTimeMillis();
                ChatResponse response = OllamaRetrySupport.executeWithRetry(
                        () -> chatModel.call(prompt),
                        defaults.getRetryMaxAttempts(),
                        defaults.getRetryInitialBackoffMs(),
                        defaults.getRetryMaxBackoffMs(),
                        cancelled
                );
                long callDurationMs = System.currentTimeMillis() - stepStart;

                int promptTokens = 0;
                int completionTokens = 0;
                int totalTokens = 0;
                if (response.getMetadata() != null && response.getMetadata().getUsage() != null) {
                    Usage usage = response.getMetadata().getUsage();
                    promptTokens = usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
                    completionTokens = usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
                    totalTokens = usage.getTotalTokens() != null ? usage.getTotalTokens() : promptTokens + completionTokens;
                    run.addTokenUsage(promptTokens, completionTokens, totalTokens);
                    runRepository.save(run);
                }

                AssistantMessage assistantMessage = response.getResult() != null
                        ? response.getResult().getOutput()
                        : null;
                if (assistantMessage == null) {
                    throw new IllegalStateException("Ollama returned an empty response with no AssistantMessage");
                }
                String reasoning = extractReasoning(assistantMessage);

                if (assistantMessage.hasToolCalls()) {
                    List<AssistantMessage.ToolCall> toolCalls = assistantMessage.getToolCalls();
                    LoopDetector.Action loopAction = loopDetector.observe(toolCalls);
                    if (loopAction == LoopDetector.Action.ABORT) {
                        recordStep(run, iteration, AgentStepPhase.ERROR, reasoning, null, null, null,
                                "Aborting due to repeated identical tool calls without progress.",
                                promptTokens, completionTokens, callDurationMs);
                        return finalizeRun(run, AgentRunStatus.STUCK_IN_LOOP, latestDraftAnswer,
                                "Agent repeated identical tool calls consecutively without making progress", iteration);
                    }
                    if (loopAction == LoopDetector.Action.NUDGE) {
                        String repeatedNames = toolCalls.stream()
                                .map(tc -> tc.name() + "(" + truncate(tc.arguments(), 160) + ")")
                                .collect(Collectors.joining(", "));
                        String nudge = "Loop guard: You already called " + repeatedNames
                                + " with the same arguments and received the result above. "
                                + "Do NOT repeat that exact call. Analyze what you already have, change strategy/arguments, or finish the task.";
                        conversation.add(new UserMessage(nudge));
                        recordStep(run, iteration, AgentStepPhase.REFLECT, reasoning, null, null, null,
                                nudge, promptTokens, completionTokens, callDurationMs);
                        continue;
                    }

                    String callSummary = toolCalls.stream()
                            .map(tc -> tc.name() + "(" + truncate(tc.arguments(), 240) + ")")
                            .collect(Collectors.joining("; "));
                    recordStep(run, iteration, AgentStepPhase.ACT, reasoning,
                            toolCalls.size() == 1 ? toolCalls.get(0).name() : "batch(" + toolCalls.size() + ")",
                            callSummary, null, assistantMessage.getText(),
                            promptTokens, completionTokens, callDurationMs);

                    long toolStart = System.currentTimeMillis();
                    ToolExecutionResult toolResult = toolCallingManager.executeToolCalls(prompt, response);
                    long toolDurationMs = System.currentTimeMillis() - toolStart;

                    List<Message> fullAfterTools = toolResult.conversationHistory();
                    int deltaStart = Math.min(window.size(), fullAfterTools.size());
                    for (int i = deltaStart; i < fullAfterTools.size(); i++) {
                        Message msg = fullAfterTools.get(i);
                        if (msg instanceof ToolResponseMessage trm) {
                            ToolResponseMessage sanitized = truncateToolResponses(trm, defaults.getMaxToolOutputChars());
                            conversation.add(sanitized);
                            for (ToolResponseMessage.ToolResponse tr : sanitized.getResponses()) {
                                String evidenceEntry = tr.name() + " => " + truncate(tr.responseData(), 400);
                                toolEvidence.add(evidenceEntry);
                                if (toolEvidence.size() > 20) {
                                    toolEvidence.remove(0);
                                }
                                recordStep(run, iteration, AgentStepPhase.OBSERVE, null,
                                        tr.name(), null, tr.responseData(), null,
                                        0, 0, toolDurationMs);
                            }
                        } else {
                            conversation.add(msg);
                        }
                    }
                    continue;
                }

                // No tool calls -> candidate final answer
                loopDetector.reset();
                String answerText = assistantMessage.getText() == null ? "" : assistantMessage.getText().trim();
                latestDraftAnswer = answerText;

                if (!run.isVerifyCompletion()) {
                    recordStep(run, iteration, AgentStepPhase.COMPLETE, reasoning, null, null, null,
                            answerText, promptTokens, completionTokens, callDurationMs);
                    return finalizeRun(run, AgentRunStatus.COMPLETED, answerText, null, iteration);
                }

                if (run.getVerificationAttempts() >= defaults.getMaxVerificationAttempts()) {
                    recordStep(run, iteration, AgentStepPhase.ERROR, reasoning, null, null, null,
                            "Max verification attempts (" + defaults.getMaxVerificationAttempts() + ") reached.",
                            promptTokens, completionTokens, callDurationMs);
                    return finalizeRun(run, AgentRunStatus.MAX_ITERATIONS_REACHED, answerText,
                            "Reached max verification attempts (" + defaults.getMaxVerificationAttempts() + ")",
                            iteration);
                }

                run.setStatus(AgentRunStatus.VERIFYING);
                run.setVerificationAttempts(run.getVerificationAttempts() + 1);
                runRepository.save(run);
                eventPublisher.publishStatus(runId, AgentRunStatus.VERIFYING, iteration,
                        "Verifying completion (attempt " + run.getVerificationAttempts() + ")");

                long verifyStart = System.currentTimeMillis();
                VerificationVerdict verdict = goalVerifier.verify(
                        run.getGoal(),
                        run.getAcceptanceCriteria(),
                        buildChecklistSummary(runId),
                        String.join("\n", toolEvidence),
                        answerText,
                        activeModel,
                        run.getThinkMode(),
                        cancelled
                );
                long verifyMs = System.currentTimeMillis() - verifyStart;
                run.addTokenUsage(verdict.promptTokens(), verdict.completionTokens(), verdict.totalTokens());
                runRepository.save(run);

                String verdictSummary = String.format(Locale.ROOT,
                        "satisfied=%s confidence=%.2f feedback=%s%s",
                        verdict.satisfied(),
                        verdict.confidence(),
                        verdict.feedback(),
                        verdict.missingItems().isEmpty() ? "" : " missing=" + verdict.missingItems());

                recordStep(run, iteration, AgentStepPhase.VERIFY, reasoning, null, null, null,
                        verdictSummary, verdict.promptTokens(), verdict.completionTokens(), verifyMs);

                if (verdict.satisfied() && verdict.confidence() >= defaults.getMinVerificationConfidence()) {
                    recordStep(run, iteration, AgentStepPhase.COMPLETE, null, null, null, null,
                            answerText, promptTokens, completionTokens, callDurationMs);
                    return finalizeRun(run, AgentRunStatus.COMPLETED, answerText, null, iteration);
                }

                // Task not yet finished -> feed critic feedback back and recurse!
                conversation.add(assistantMessage);
                StringBuilder feedbackMsg = new StringBuilder();
                feedbackMsg.append("Verification check found the task is NOT yet complete. ")
                        .append("Keep working using tools until every item is solved.\n")
                        .append("Verifier feedback: ").append(verdict.feedback());
                if (!verdict.missingItems().isEmpty()) {
                    feedbackMsg.append("\nMissing items to fix:\n");
                    for (String item : verdict.missingItems()) {
                        feedbackMsg.append("- ").append(item).append("\n");
                    }
                }
                conversation.add(new UserMessage(feedbackMsg.toString()));

                run.setStatus(AgentRunStatus.RUNNING);
                runRepository.save(run);
                eventPublisher.publishStatus(runId, AgentRunStatus.RUNNING, iteration,
                        "Verification rejected draft; continuing recursion");
                recordStep(run, iteration, AgentStepPhase.REFLECT, null, null, null, null,
                        feedbackMsg.toString(), 0, 0, 0L);
            }
        } catch (CancellationException ce) {
            log.info("Agent run cancelled: {}", ce.getMessage());
            return finalizeRun(run, AgentRunStatus.CANCELLED, latestDraftAnswer,
                    ce.getMessage(), run.getIterationCount());
        } catch (Exception ex) {
            log.error("Agent run failed at iteration {}: {}", run.getIterationCount(), ex.getMessage(), ex);
            recordStep(run, run.getIterationCount(), AgentStepPhase.ERROR, null, null, null, null,
                    "Fatal error: " + ex.getMessage(), 0, 0, 0L);
            return finalizeRun(run, AgentRunStatus.FAILED, latestDraftAnswer,
                    ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName(),
                    run.getIterationCount());
        } finally {
            controlRegistry.unregister(runId);
            restoreMdc(MDC_RUN_ID, previousRunId);
            restoreMdc(MDC_ITERATION, previousIteration);
        }
    }

    /**
     * Seeds the conversation with the concise system prompt and the user's goal plus optional acceptance criteria.
     * Used to anchor every recursive turn and context-compacted window to the original objective.
     */
    private List<Message> buildInitialConversation(AgentRun run) {
        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append("Goal:\n").append(run.getGoal());
        if (run.getAcceptanceCriteria() != null && !run.getAcceptanceCriteria().isBlank()) {
            userPrompt.append("\n\nAcceptance Criteria:\n").append(run.getAcceptanceCriteria());
        }
        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(AgentPrompts.SYSTEM_PROMPT));
        messages.add(new UserMessage(userPrompt.toString()));
        return messages;
    }

    /**
     * Builds per-turn OllamaChatOptions including the selected model, temperature, numCtx, tool callbacks, hidden ToolContext(runId), and think mode.
     * Used on each agent iteration so runtime model switching applies consistently without mutating global bean state.
     */
    private OllamaChatOptions buildChatOptions(AgentRun run, String activeModel) {
        AgentProperties.Defaults defaults = properties.getDefaults();
        OllamaChatOptions.Builder builder = OllamaChatOptions.builder();
        builder.model(activeModel);
        builder.temperature(defaults.getTemperature());
        builder.numCtx(defaults.getNumCtx());
        builder.toolCallbacks(toolRegistry.getToolCallbacks());
        builder.toolContext(Map.of(TaskChecklistTools.RUN_ID_CONTEXT_KEY, run.getId()));
        applyThinkMode(builder, run.getThinkMode());
        return builder.build();
    }

    /**
     * Maps the request's string thinkMode (off, none, false, true, low, medium, high) to Spring AI's OllamaChatOptions thinking toggle.
     * Leaves the think option unset for 'off'/'none' so non-thinking models (e.g. llama3.2:latest) do not fail with HTTP 400.
     */
    private void applyThinkMode(OllamaChatOptions.Builder builder, String thinkMode) {
        if (thinkMode == null) {
            return;
        }
        switch (thinkMode.trim().toLowerCase(Locale.ROOT)) {
            case "true", "on" -> builder.enableThinking();
            case "false" -> builder.disableThinking();
            case "low" -> builder.thinkLow();
            case "medium" -> builder.thinkMedium();
            case "high" -> builder.thinkHigh();
            default -> {
                // 'off' / 'none': omit think parameter entirely for models that do not support thinking.
            }
        }
    }

    /**
     * Compacts the message history to maxMessages by keeping the system prompt, original goal, and most recent turns
     * without ever splitting an AssistantMessage(toolCalls) away from its matching ToolResponseMessage.
     * Used to stay within Ollama's numCtx context window on long recursive runs while keeping tool protocol valid.
     */
    List<Message> compactConversation(List<Message> fullHistory, int maxMessages) {
        if (fullHistory.size() <= maxMessages || fullHistory.size() <= 4) {
            return new ArrayList<>(fullHistory);
        }
        int keepTail = Math.max(2, maxMessages - 2);
        int startIndex = Math.max(2, fullHistory.size() - keepTail);

        // Advance startIndex past orphaned ToolResponseMessages so tool call pairs stay intact
        while (startIndex < fullHistory.size() && fullHistory.get(startIndex) instanceof ToolResponseMessage) {
            startIndex++;
        }

        List<Message> compacted = new ArrayList<>();
        compacted.add(fullHistory.get(0));
        compacted.add(fullHistory.get(1));
        if (startIndex > 2) {
            compacted.add(new UserMessage(
                    "[Context compacted: " + (startIndex - 2) + " earlier intermediate messages omitted to stay within context window. "
                            + "Use getChecklist or workspace tools if you need to recall earlier details.]"));
        }
        for (int i = startIndex; i < fullHistory.size(); i++) {
            compacted.add(fullHistory.get(i));
        }
        return compacted;
    }

    /**
     * Caps each ToolResponse payload to maxChars while preserving tool call ID, name, and metadata.
     * Used so a single oversized file or response cannot evict the entire working memory of a local 4B model.
     */
    private ToolResponseMessage truncateToolResponses(ToolResponseMessage original, int maxChars) {
        boolean modified = false;
        List<ToolResponseMessage.ToolResponse> updated = new ArrayList<>(original.getResponses().size());
        for (ToolResponseMessage.ToolResponse tr : original.getResponses()) {
            String data = tr.responseData();
            if (data != null && data.length() > maxChars) {
                modified = true;
                String trimmed = data.substring(0, maxChars)
                        + "\n...[truncated " + (data.length() - maxChars) + " chars]";
                updated.add(new ToolResponseMessage.ToolResponse(tr.id(), tr.name(), trimmed));
            } else {
                updated.add(tr);
            }
        }
        if (!modified) {
            return original;
        }
        return ToolResponseMessage.builder()
                .responses(updated)
                .metadata(original.getMetadata())
                .build();
    }

    /**
     * Formats persisted checklist items for the current run into a compact bullet list.
     * Used as grounded progress evidence inside GoalVerifier prompts.
     */
    private String buildChecklistSummary(String runId) {
        List<AgentTaskItem> items = taskItemRepository.findByRunIdOrderByIdAsc(runId);
        if (items.isEmpty()) {
            return "(no checklist items recorded)";
        }
        return items.stream()
                .map(i -> "- [" + i.getStatus() + "] " + i.getItemKey() + ": " + i.getDescription())
                .collect(Collectors.joining("\n"));
    }

    /**
     * Persists a single AgentStep row in its own short DB transaction and immediately publishes it to SSE subscribers.
     * Used so clients see real-time progress without holding a JDBC connection open during slow Ollama calls.
     */
    private AgentStep recordStep(AgentRun run,
                                 int iteration,
                                 AgentStepPhase phase,
                                 String reasoning,
                                 String toolName,
                                 String toolArguments,
                                 String toolOutput,
                                 String content,
                                 int promptTokens,
                                 int completionTokens,
                                 long durationMs) {
        AgentStep step = new AgentStep();
        step.setRunId(run.getId());
        step.setIteration(iteration);
        step.setPhase(phase);
        step.setReasoning(reasoning);
        step.setToolName(toolName);
        step.setToolArguments(toolArguments);
        step.setToolOutput(toolOutput);
        step.setContent(content);
        step.setPromptTokens(promptTokens);
        step.setCompletionTokens(completionTokens);
        step.setDurationMs(durationMs);
        AgentStep saved = stepRepository.save(step);
        eventPublisher.publishStep(run.getId(), AgentStepResponse.from(saved));
        return saved;
    }

    /**
     * Persists terminal status, final answer/error, and completedAt timestamp, then emits final SSE status and done events.
     * Used as the single exit path guaranteeing every run closes cleanly across completion, failure, loop, timeout, budget, or cancel.
     */
    private AgentRun finalizeRun(AgentRun run,
                                 AgentRunStatus status,
                                 String finalAnswer,
                                 String errorMessage,
                                 int iteration) {
        run.setStatus(status);
        run.setFinalAnswer(finalAnswer);
        run.setErrorMessage(errorMessage);
        run.setCompletedAt(Instant.now());
        AgentRun saved = runRepository.save(run);
        eventPublisher.publishStatus(run.getId(), status, iteration,
                errorMessage != null ? errorMessage : "Finished with status " + status.name());
        eventPublisher.publishDone(run.getId(), status, finalAnswer, errorMessage);
        log.info("Agent run finished: status={} iterations={} verifyAttempts={} tokens={}",
                status, saved.getIterationCount(), saved.getVerificationAttempts(), saved.getTotalTokens());
        return saved;
    }

    /**
     * Concatenates non-blank ReasoningPart blocks emitted by reasoning-capable models such as Qwen 3/3.5.
     * Used to persist and display optional thinking traces separately from the visible answer.
     */
    private String extractReasoning(AssistantMessage assistantMessage) {
        List<ReasoningPart> parts = assistantMessage.getReasoning();
        if (parts == null || parts.isEmpty()) {
            return null;
        }
        String joined = parts.stream()
                .map(ReasoningPart::text)
                .filter(Objects::nonNull)
                .filter(s -> !s.isBlank())
                .collect(Collectors.joining("\n"));
        return joined.isBlank() ? null : joined;
    }

    /**
     * Resolves the effective model name from ChatModel.getOptions(), falling back to configured property value.
     * Used to record the actual model on AgentRun and explicitly set it on OllamaChatOptions per turn.
     */
    private String resolveModelName() {
        if (chatModel.getOptions() != null
                && chatModel.getOptions().getModel() != null
                && !chatModel.getOptions().getModel().isBlank()) {
            return chatModel.getOptions().getModel();
        }
        return configuredModel;
    }

    /**
     * Shortens long strings for compact step logs and tool evidence summaries.
     * Used to keep DB audit fields, prompts, and SSE payloads concise.
     */
    private String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxChars ? text : text.substring(0, maxChars) + "...";
    }

    /**
     * Restores or clears an SLF4J MDC key after a run finishes.
     * Used in the finally block so pooled worker threads never leak a previous run's runId/iteration into later logs.
     */
    private void restoreMdc(String key, String previous) {
        if (previous != null) {
            MDC.put(key, previous);
        } else {
            MDC.remove(key);
        }
    }
}
