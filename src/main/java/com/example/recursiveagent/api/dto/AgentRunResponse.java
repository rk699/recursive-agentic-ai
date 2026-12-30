package com.example.recursiveagent.api.dto;

import com.example.recursiveagent.domain.AgentRun;
import com.example.recursiveagent.domain.AgentRunStatus;

import java.time.Instant;
import java.util.List;

public record AgentRunResponse(
        String id,
        String goal,
        String acceptanceCriteria,
        AgentRunStatus status,
        String finalAnswer,
        String errorMessage,
        int iterationCount,
        int maxIterations,
        int verificationAttempts,
        boolean verifyCompletion,
        String thinkMode,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        String modelName,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        List<AgentTaskItemResponse> checklist,
        List<AgentStepResponse> steps
) {
    /**
     * Maps an AgentRun entity together with its ordered steps and checklist items into the full API detail DTO.
     * Used by GET /runs/{runId} and POST /runs/sync to expose the complete execution trace without leaking JPA entities.
     */
    public static AgentRunResponse from(AgentRun run,
                                        List<AgentStepResponse> steps,
                                        List<AgentTaskItemResponse> checklist) {
        return new AgentRunResponse(
                run.getId(),
                run.getGoal(),
                run.getAcceptanceCriteria(),
                run.getStatus(),
                run.getFinalAnswer(),
                run.getErrorMessage(),
                run.getIterationCount(),
                run.getMaxIterations(),
                run.getVerificationAttempts(),
                run.isVerifyCompletion(),
                run.getThinkMode(),
                run.getPromptTokens(),
                run.getCompletionTokens(),
                run.getTotalTokens(),
                run.getModelName(),
                run.getCreatedAt(),
                run.getUpdatedAt(),
                run.getCompletedAt(),
                checklist,
                steps
        );
    }
}
