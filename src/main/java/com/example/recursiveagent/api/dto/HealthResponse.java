package com.example.recursiveagent.api.dto;

import java.time.Instant;
import java.util.List;

/**
 * Response payload returned by GET /api/v1/health summarizing service and Ollama readiness.
 * Used for lightweight uptime checks and confirming which tools/model are active.
 */
public record HealthResponse(
        String status,
        boolean ollamaReachable,
        String ollamaBaseUrl,
        String model,
        int activeRuns,
        List<String> registeredTools,
        Instant timestamp
) {
}
