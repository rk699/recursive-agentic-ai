package com.example.recursiveagent.repository;

import com.example.recursiveagent.domain.AgentRun;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AgentRunRepository extends JpaRepository<AgentRun, String> {

    /**
     * Fetches the most recent agent runs ordered newest-first up to the provided page size.
     * Used by GET /api/v1/agent/runs and the web console sidebar to list execution history safely without unbounded queries.
     */
    List<AgentRun> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
