package com.example.recursiveagent.api.dto;

import java.util.List;

/**
 * Response payload returned by GET /api/v1/models listing the default and locally installed Ollama models.
 * Used by the UI model switcher dropdown so users can switch models without restarting the application.
 */
public record ModelsResponse(
        String defaultModel,
        List<String> availableModels,
        boolean ollamaReachable
) {
}
