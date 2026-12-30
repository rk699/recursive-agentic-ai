package com.example.recursiveagent.agent;

import com.example.recursiveagent.config.AgentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

@Component
public class GoalVerifier {

    private static final Logger log = LoggerFactory.getLogger(GoalVerifier.class);
    private static final Pattern THINK_BLOCK = Pattern.compile("(?s)<think>.*?</think>");
    private static final Pattern CODE_FENCE = Pattern.compile("(?s)```(?:json)?\\s*(.*?)\\s*```");

    private final ChatModel chatModel;
    private final ObjectMapper objectMapper;
    private final AgentProperties properties;
    private final String configuredModel;

    public GoalVerifier(ChatModel chatModel,
                        ObjectMapper objectMapper,
                        AgentProperties properties,
                        @Value("${spring.ai.ollama.chat.options.model:${spring.ai.ollama.chat.model:llama3.2:latest}}")
                        String configuredModel) {
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.configuredModel = configuredModel;
    }

    /**
     * Calls the LLM in deterministic JSON mode using the configured default model and thinkMode to judge task completion.
     * Kept as a convenience overload delegating to the model-aware verify method.
     */
    public VerificationVerdict verify(String goal,
                                      String acceptanceCriteria,
                                      String checklistSummary,
                                      String toolEvidenceSummary,
                                      String draftFinalAnswer,
                                      AtomicBoolean cancelled) {
        return verify(goal, acceptanceCriteria, checklistSummary, toolEvidenceSummary,
                draftFinalAnswer, null, null, cancelled);
    }

    /**
     * Calls the LLM in deterministic JSON mode (temperature 0.0) using the run's selected model and thinkMode to judge task completion.
     * Used as the critic gate in the Actor-Verifier loop so switching models updates both the actor and verifier consistently.
     */
    public VerificationVerdict verify(String goal,
                                      String acceptanceCriteria,
                                      String checklistSummary,
                                      String toolEvidenceSummary,
                                      String draftFinalAnswer,
                                      String modelOverride,
                                      String thinkModeOverride,
                                      AtomicBoolean cancelled) {
        String userPrompt = buildVerificationPrompt(
                goal, acceptanceCriteria, checklistSummary, toolEvidenceSummary, draftFinalAnswer);

        String targetModel = (modelOverride != null && !modelOverride.isBlank())
                ? modelOverride.trim()
                : resolveModelName();

        OllamaChatOptions.Builder optionsBuilder = OllamaChatOptions.builder();
        optionsBuilder.model(targetModel);
        optionsBuilder.temperature(0.0);
        optionsBuilder.numCtx(properties.getDefaults().getNumCtx());
        optionsBuilder.format("json");
        String effectiveThinkMode = (thinkModeOverride != null && !thinkModeOverride.isBlank())
                ? thinkModeOverride.trim()
                : properties.getDefaults().getThinkMode();
        if (effectiveThinkMode != null
                && !effectiveThinkMode.equalsIgnoreCase("off")
                && !effectiveThinkMode.equalsIgnoreCase("none")) {
            optionsBuilder.disableThinking();
        }

        Prompt prompt = new Prompt(
                List.<Message>of(
                        new SystemMessage(AgentPrompts.VERIFIER_SYSTEM_PROMPT),
                        new UserMessage(userPrompt)
                ),
                optionsBuilder.build()
        );

        AgentProperties.Defaults defaults = properties.getDefaults();
        ChatResponse response = OllamaRetrySupport.executeWithRetry(
                () -> chatModel.call(prompt),
                defaults.getRetryMaxAttempts(),
                defaults.getRetryInitialBackoffMs(),
                defaults.getRetryMaxBackoffMs(),
                cancelled
        );

        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;
        if (response.getMetadata() != null && response.getMetadata().getUsage() != null) {
            Usage usage = response.getMetadata().getUsage();
            promptTokens = usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
            completionTokens = usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
            totalTokens = usage.getTotalTokens() != null ? usage.getTotalTokens() : promptTokens + completionTokens;
        }

        String rawText = response.getResult() != null && response.getResult().getOutput() != null
                ? response.getResult().getOutput().getText()
                : "";

        return parseVerdict(rawText, promptTokens, completionTokens, totalTokens);
    }

    /**
     * Extracts and parses a VerificationVerdict JSON object from raw model text, returning a safe retry verdict on parse failure.
     * Used so formatting quirks from 4B models trigger a clean retry instead of crashing the entire agent run.
     */
    VerificationVerdict parseVerdict(String rawText, int promptTokens, int completionTokens, int totalTokens) {
        String jsonCandidate = extractJsonObject(rawText);
        if (jsonCandidate == null) {
            log.warn("Verifier returned non-JSON response: {}", truncate(rawText, 300));
            return new VerificationVerdict(
                    false,
                    0.0,
                    "Verifier could not parse JSON output; double-check all requirements and provide a clear complete answer.",
                    List.of("Ensure every requirement in the goal is explicitly addressed and verified."),
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    true
            );
        }
        try {
            JsonNode root = objectMapper.readTree(jsonCandidate);
            boolean satisfied = root.path("satisfied").asBoolean(false);
            double confidence = root.path("confidence").asDouble(satisfied ? 0.8 : 0.3);
            String feedback = root.path("feedback").asString("");
            List<String> missingItems = new ArrayList<>();
            JsonNode missingNode = root.path("missingItems");
            if (missingNode.isArray()) {
                for (JsonNode item : missingNode) {
                    String text = item.asString("");
                    if (!text.isBlank()) {
                        missingItems.add(text.trim());
                    }
                }
            }
            return new VerificationVerdict(
                    satisfied, confidence, feedback, missingItems,
                    promptTokens, completionTokens, totalTokens, false
            );
        } catch (Exception e) {
            log.warn("Failed parsing verifier JSON '{}': {}", truncate(jsonCandidate, 300), e.getMessage());
            return new VerificationVerdict(
                    false,
                    0.0,
                    "Verifier JSON parse error; re-check goal completion carefully.",
                    List.of("Re-verify all task outputs and summarize them clearly."),
                    promptTokens,
                    completionTokens,
                    totalTokens,
                    true
            );
        }
    }

    /**
     * Assembles the structured critic prompt containing the goal, acceptance criteria, checklist state, tool evidence, and draft answer.
     * Used to ground the verifier in actual tool observations rather than letting it trust the agent's self-reported claims alone.
     */
    private String buildVerificationPrompt(String goal,
                                           String acceptanceCriteria,
                                           String checklistSummary,
                                           String toolEvidenceSummary,
                                           String draftFinalAnswer) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Original Goal\n").append(goal).append("\n\n");
        if (acceptanceCriteria != null && !acceptanceCriteria.isBlank()) {
            sb.append("## Acceptance Criteria\n").append(acceptanceCriteria).append("\n\n");
        }
        if (checklistSummary != null && !checklistSummary.isBlank()) {
            sb.append("## Checklist State\n").append(checklistSummary).append("\n\n");
        }
        if (toolEvidenceSummary != null && !toolEvidenceSummary.isBlank()) {
            sb.append("## Tool Execution Evidence\n").append(toolEvidenceSummary).append("\n\n");
        }
        sb.append("## Agent Draft Final Answer\n")
                .append(draftFinalAnswer == null || draftFinalAnswer.isBlank() ? "(empty answer)" : draftFinalAnswer)
                .append("\n\nEvaluate whether the goal is fully complete.");
        return sb.toString();
    }

    /**
     * Strips optional <think> blocks and markdown code fences, then slices out the outermost JSON object '{...}'.
     * Used to handle small-model formatting noise even when Ollama JSON format mode is requested.
     */
    private String extractJsonObject(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = THINK_BLOCK.matcher(raw).replaceAll("").trim();
        var fenceMatcher = CODE_FENCE.matcher(cleaned);
        if (fenceMatcher.find()) {
            cleaned = fenceMatcher.group(1).trim();
        }
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        return cleaned.substring(start, end + 1);
    }

    /**
     * Resolves the effective model name from ChatModel.getOptions(), falling back to configured property value.
     * Used so verifier calls target the same model as the main loop while remaining mock-friendly in tests.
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
     * Truncates text safely to a maximum length for compact warning logs.
     * Used when logging malformed verifier outputs so logs stay readable and bounded.
     */
    private String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
