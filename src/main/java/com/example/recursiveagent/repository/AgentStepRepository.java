package com.example.recursiveagent.repository;

import com.example.recursiveagent.domain.AgentStep;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AgentStepRepository extends JpaRepository<AgentStep, Long> {

    /**
     * Loads all persisted execution steps for a run in strict chronological insertion order.
     * Used by GET /api/v1/agent/runs/{runId} and SSE replay in streamRun so clients always see the exact sequence of actions.
     */
    List<AgentStep> findByRunIdOrderByIdAsc(String runId);
}
