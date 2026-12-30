package com.example.recursiveagent.api.dto;

import com.example.recursiveagent.domain.AgentStep;
import com.example.recursiveagent.domain.AgentStepPhase;

import java.time.Instant;

public record AgentStepResponse(
        Long id,
        int iteration,
        AgentStepPhase phase,
        String reasoning,
        String toolName,
        String toolArguments,
        String toolOutput,
        String content,
        int promptTokens,
        int completionTokens,
        long durationMs,
        Instant createdAt
) {
    /**
     * Maps an AgentStep JPA entity into an immutable JSON response DTO.
     * Used identically by REST detail responses, SSE replay, and live SSE broadcasts so event schemas stay consistent.
     */
    public static AgentStepResponse from(AgentStep step) {
        return new AgentStepResponse(
                step.getId(),
                step.getIteration(),
                step.getPhase(),
                step.getReasoning(),
                step.getToolName(),
                step.getToolArguments(),
                step.getToolOutput(),
                step.getContent(),
                step.getPromptTokens(),
                step.getCompletionTokens(),
                step.getDurationMs(),
                step.getCreatedAt()
        );
    }
}
