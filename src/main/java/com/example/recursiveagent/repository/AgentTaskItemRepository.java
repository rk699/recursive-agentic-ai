package com.example.recursiveagent.repository;

import com.example.recursiveagent.domain.AgentTaskItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AgentTaskItemRepository extends JpaRepository<AgentTaskItem, Long> {

    /**
     * Loads all checklist items created during a run in insertion order.
     * Used by TaskChecklistTools.getChecklist, GoalVerifier evidence building, and API detail responses.
     */
    List<AgentTaskItem> findByRunIdOrderByIdAsc(String runId);

    /**
     * Looks up a single checklist item by run UUID and sub-task key.
     * Used by TaskChecklistTools.upsertChecklistItem to update existing items idempotently instead of creating duplicates.
     */
    Optional<AgentTaskItem> findByRunIdAndItemKey(String runId, String itemKey);
}
