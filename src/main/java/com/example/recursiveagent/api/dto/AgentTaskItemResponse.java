package com.example.recursiveagent.api.dto;

import com.example.recursiveagent.domain.AgentTaskItem;

import java.time.Instant;

public record AgentTaskItemResponse(
        String key,
        String description,
        String status,
        String notes,
        Instant updatedAt
) {
    /**
     * Maps an AgentTaskItem JPA entity into an immutable checklist entry DTO.
     * Used inside AgentRunResponse so clients can inspect per-task completion states.
     */
    public static AgentTaskItemResponse from(AgentTaskItem item) {
        return new AgentTaskItemResponse(
                item.getItemKey(),
                item.getDescription(),
                item.getStatus(),
                item.getNotes(),
                item.getUpdatedAt()
        );
    }
}
