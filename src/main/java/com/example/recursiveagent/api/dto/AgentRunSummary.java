package com.example.recursiveagent.api.dto;

import com.example.recursiveagent.domain.AgentRun;
import com.example.recursiveagent.domain.AgentRunStatus;

import java.time.Instant;

public record AgentRunSummary(
        String id,
        String goal,
        AgentRunStatus status,
        int iterationCount,
        int maxIterations,
        int verificationAttempts,
        long totalTokens,
        String modelName,
        Instant createdAt,
        Instant completedAt,
        String statusUrl,
        String streamUrl
) {
    /**
     * Maps an AgentRun entity into a lightweight summary DTO with pre-built statusUrl and streamUrl links.
     * Used by POST /runs, GET /runs, and POST /runs/{runId}/cancel to avoid returning bulky step arrays when not needed.
     */
    public static AgentRunSummary from(AgentRun run) {
        return new AgentRunSummary(
                run.getId(),
                run.getGoal(),
                run.getStatus(),
                run.getIterationCount(),
                run.getMaxIterations(),
                run.getVerificationAttempts(),
                run.getTotalTokens(),
                run.getModelName(),
                run.getCreatedAt(),
                run.getCompletedAt(),
                "/api/v1/agent/runs/" + run.getId(),
                "/api/v1/agent/runs/" + run.getId() + "/stream"
        );
    }
}
