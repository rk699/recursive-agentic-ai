package com.example.recursiveagent.agent;

import com.example.recursiveagent.config.AgentProperties;
import com.example.recursiveagent.domain.AgentRun;
import com.example.recursiveagent.domain.AgentRunStatus;
import com.example.recursiveagent.domain.AgentStep;
import com.example.recursiveagent.domain.AgentStepPhase;
import com.example.recursiveagent.repository.AgentRunRepository;
import com.example.recursiveagent.repository.AgentStepRepository;
import com.example.recursiveagent.repository.AgentTaskItemRepository;
import com.example.recursiveagent.tool.CalculatorTools;
import com.example.recursiveagent.tool.DateTimeTools;
import com.example.recursiveagent.tool.HttpFetchTools;
import com.example.recursiveagent.tool.TaskChecklistTools;
import com.example.recursiveagent.tool.WorkspaceFileTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RecursiveAgentOrchestratorTest {

    @TempDir
    Path tempDir;

    private AgentProperties properties;
    private AgentRunRepository runRepository;
    private AgentStepRepository stepRepository;
    private AgentTaskItemRepository taskItemRepository;
    private Map<String, AgentRun> runs;
    private List<AgentStep> steps;
    private AgentRunControlRegistry controlRegistry;

    @BeforeEach
    void setUp() {
        properties = new AgentProperties();
        properties.getWorkspace().setRoot(tempDir.toString());
        properties.getDefaults().setMaxIterations(8);
        properties.getDefaults().setMaxVerificationAttempts(4);
        properties.getDefaults().setMinVerificationConfidence(0.75);
        properties.getDefaults().setMaxConsecutiveIdenticalCalls(2);
        properties.getDefaults().setRetryMaxAttempts(2);
        properties.getDefaults().setRetryInitialBackoffMs(10L);
        properties.getDefaults().setRetryMaxBackoffMs(20L);

        runs = new ConcurrentHashMap<>();
        steps = new ArrayList<>();
        AtomicLong stepIdSeq = new AtomicLong(1);

        runRepository = mock(AgentRunRepository.class);
        when(runRepository.save(any(AgentRun.class))).thenAnswer(inv -> {
            AgentRun r = inv.getArgument(0);
            runs.put(r.getId(), r);
            return r;
        });
        when(runRepository.findById(any(String.class))).thenAnswer(inv -> Optional.ofNullable(runs.get(inv.getArgument(0))));

        stepRepository = mock(AgentStepRepository.class);
        when(stepRepository.save(any(AgentStep.class))).thenAnswer(inv -> {
            AgentStep s = inv.getArgument(0);
            steps.add(s);
            return s;
        });
        when(stepRepository.findByRunIdOrderByIdAsc(any(String.class))).thenReturn(steps);

        taskItemRepository = mock(AgentTaskItemRepository.class);
        when(taskItemRepository.findByRunIdOrderByIdAsc(any(String.class))).thenReturn(List.of());
        when(taskItemRepository.findByRunIdAndItemKey(any(String.class), any(String.class))).thenReturn(Optional.empty());

        controlRegistry = new AgentRunControlRegistry();
        stepIdSeq.get();
    }

    @Test
    void executesToolLoopRecursesOnVerifierRejectionAndCompletes() {
        Deque<ChatResponse> script = new ArrayDeque<>();
        // Turn 1: agent calls calculate tool
        script.add(toolCallResponse("call-1", "calculate", "{\"expression\":\"25 * 4\"}"));
        // Turn 2: agent gives incomplete draft answer
        script.add(textResponse("The calculation result is 100.", 120, 30));
        // Turn 3 (verifier): rejects because report file wasn't written
        script.add(textResponse(
                "{\"satisfied\":false,\"confidence\":0.4,\"feedback\":\"File missing\",\"missingItems\":[\"Write result to result.txt\"]}",
                80, 25));
        // Turn 4: agent writes result.txt
        script.add(toolCallResponse("call-2", "writeWorkspaceFile",
                "{\"relativePath\":\"result.txt\",\"content\":\"100\"}"));
        // Turn 5: agent produces complete answer
        script.add(textResponse("Calculated 25 * 4 = 100 and saved it to result.txt.", 140, 35));
        // Turn 6 (verifier): accepts
        script.add(textResponse(
                "{\"satisfied\":true,\"confidence\":0.96,\"feedback\":\"All criteria met\",\"missingItems\":[]}",
                90, 20));

        RecursiveAgentOrchestrator orchestrator = createOrchestrator(prompt -> script.removeFirst());
        AgentRun run = newRun("run-1", "Compute 25*4 and save to result.txt", 8, 50000, true);
        runRepository.save(run);

        AgentRun finished = orchestrator.execute("run-1");

        assertThat(finished.getStatus()).isEqualTo(AgentRunStatus.COMPLETED);
        assertThat(finished.getVerificationAttempts()).isEqualTo(2);
        assertThat(finished.getIterationCount()).isEqualTo(4);
        assertThat(finished.getFinalAnswer()).contains("result.txt");
        assertThat(tempDir.resolve("result.txt")).exists().hasContent("100");
        assertThat(steps).extracting(AgentStep::getPhase)
                .contains(AgentStepPhase.PLAN, AgentStepPhase.ACT, AgentStepPhase.OBSERVE,
                        AgentStepPhase.VERIFY, AgentStepPhase.REFLECT, AgentStepPhase.COMPLETE);
    }

    @Test
    void abortsWithStuckInLoopAfterRepeatedIdenticalToolCalls() {
        RecursiveAgentOrchestrator orchestrator = createOrchestrator(prompt ->
                toolCallResponse("dup", "calculate", "{\"expression\":\"2 + 2\"}"));
        AgentRun run = newRun("run-loop", "Keep repeating", 8, 50000, false);
        runRepository.save(run);

        AgentRun finished = orchestrator.execute("run-loop");

        assertThat(finished.getStatus()).isEqualTo(AgentRunStatus.STUCK_IN_LOOP);
        assertThat(steps).extracting(AgentStep::getPhase).contains(AgentStepPhase.REFLECT, AgentStepPhase.ERROR);
    }

    @Test
    void stopsWhenMaxIterationsReached() {
        AtomicLong counter = new AtomicLong(1);
        RecursiveAgentOrchestrator orchestrator = createOrchestrator(prompt -> {
            long n = counter.getAndIncrement();
            return toolCallResponse("c-" + n, "calculate", "{\"expression\":\"" + n + " + 1\"}");
        });
        AgentRun run = newRun("run-max", "Never finish", 3, 50000, false);
        runRepository.save(run);

        AgentRun finished = orchestrator.execute("run-max");

        assertThat(finished.getStatus()).isEqualTo(AgentRunStatus.MAX_ITERATIONS_REACHED);
        assertThat(finished.getIterationCount()).isEqualTo(3);
    }

    @Test
    void stopsWhenTokenBudgetExceeded() {
        RecursiveAgentOrchestrator orchestrator = createOrchestrator(prompt ->
                toolCallResponse("c-1", "calculate", "{\"expression\":\"1 + 1\"}", 800, 300));
        AgentRun run = newRun("run-budget", "Exceed tokens", 8, 1000, false);
        runRepository.save(run);

        AgentRun finished = orchestrator.execute("run-budget");

        assertThat(finished.getStatus()).isEqualTo(AgentRunStatus.BUDGET_EXCEEDED);
        assertThat(finished.getTotalTokens()).isGreaterThanOrEqualTo(1000);
    }

    @Test
    void retriesTransientOllamaConnectionFailureAndSucceeds() {
        AtomicLong attempts = new AtomicLong(0);
        RecursiveAgentOrchestrator orchestrator = createOrchestrator(prompt -> {
            if (attempts.incrementAndGet() == 1) {
                throw new ResourceAccessException("Temporary connection reset");
            }
            return textResponse("Recovered and completed.", 50, 20);
        });
        AgentRun run = newRun("run-retry", "Recover from transient error", 5, 50000, false);
        runRepository.save(run);

        AgentRun finished = orchestrator.execute("run-retry");

        assertThat(finished.getStatus()).isEqualTo(AgentRunStatus.COMPLETED);
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void stopsCleanlyWhenCancelled() {
        AtomicLong calls = new AtomicLong(0);
        RecursiveAgentOrchestrator orchestrator = createOrchestrator(prompt -> {
            long n = calls.incrementAndGet();
            if (n == 1) {
                controlRegistry.requestCancel("run-cancel");
            }
            return toolCallResponse("c-" + n, "calculate", "{\"expression\":\"" + n + " + 1\"}");
        });
        AgentRun run = newRun("run-cancel", "Cancel mid-flight", 8, 50000, false);
        runRepository.save(run);

        AgentRun finished = orchestrator.execute("run-cancel");

        assertThat(finished.getStatus()).isEqualTo(AgentRunStatus.CANCELLED);
    }

    private RecursiveAgentOrchestrator createOrchestrator(java.util.function.Function<Prompt, ChatResponse> responder) {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> responder.apply(inv.getArgument(0)));

        @SuppressWarnings("unchecked")
        ObjectProvider<HttpFetchTools> httpProvider = mock(ObjectProvider.class);
        when(httpProvider.getIfAvailable()).thenReturn(null);

        AgentToolRegistry toolRegistry = new AgentToolRegistry(
                new WorkspaceFileTools(properties),
                new CalculatorTools(),
                new TaskChecklistTools(taskItemRepository),
                new DateTimeTools(),
                httpProvider
        );

        ToolCallingManager toolCallingManager = ToolCallingManager.builder()
                .toolExecutionExceptionProcessor(new DefaultToolExecutionExceptionProcessor(false))
                .build();

        GoalVerifier verifier = new GoalVerifier(chatModel, JsonMapper.builder().build(), properties, "llama3.2:latest");
        AgentEventPublisher eventPublisher = new AgentEventPublisher();

        return new RecursiveAgentOrchestrator(
                chatModel,
                toolCallingManager,
                toolRegistry,
                verifier,
                runRepository,
                stepRepository,
                taskItemRepository,
                eventPublisher,
                controlRegistry,
                properties,
                "llama3.2:latest"
        );
    }

    private AgentRun newRun(String id, String goal, int maxIterations, int maxTokens, boolean verify) {
        AgentRun run = new AgentRun();
        run.setId(id);
        run.setGoal(goal);
        run.setStatus(AgentRunStatus.QUEUED);
        run.setMaxIterations(maxIterations);
        run.setMaxTotalTokens(maxTokens);
        run.setMaxDurationSeconds(60);
        run.setVerifyCompletion(verify);
        run.setThinkMode("off");
        return run;
    }

    private ChatResponse textResponse(String text, int promptTokens, int completionTokens) {
        AssistantMessage msg = new AssistantMessage(text);
        ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .usage(fixedUsage(promptTokens, completionTokens))
                .build();
        return new ChatResponse(List.of(new Generation(msg)), metadata);
    }

    private ChatResponse toolCallResponse(String id, String toolName, String argsJson) {
        return toolCallResponse(id, toolName, argsJson, 100, 25);
    }

    private ChatResponse toolCallResponse(String id, String toolName, String argsJson,
                                          int promptTokens, int completionTokens) {
        AssistantMessage.ToolCall tc = new AssistantMessage.ToolCall(id, "function", toolName, argsJson);
        AssistantMessage msg = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(tc))
                .build();
        ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .usage(fixedUsage(promptTokens, completionTokens))
                .build();
        return new ChatResponse(List.of(new Generation(msg)), metadata);
    }

    private Usage fixedUsage(int prompt, int completion) {
        return new Usage() {
            @Override
            public Integer getPromptTokens() {
                return prompt;
            }

            @Override
            public Integer getCompletionTokens() {
                return completion;
            }

            @Override
            public Object getNativeUsage() {
                return Map.of();
            }
        };
    }
}
