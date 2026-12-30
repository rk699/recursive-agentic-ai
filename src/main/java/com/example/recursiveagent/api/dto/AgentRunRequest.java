package com.example.recursiveagent.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Validated request payload submitted to start an async or synchronous recursive agent run.
 * Used by AgentController to reject blank goals or out-of-range guardrails before allocating resources.
 */
public record AgentRunRequest(
        @NotBlank(message = "goal must not be blank")
        @Size(max = 8000, message = "goal must be at most 8000 characters")
        String goal,

        @Size(max = 4000, message = "acceptanceCriteria must be at most 4000 characters")
        String acceptanceCriteria,

        @Min(value = 1, message = "maxIterations must be >= 1")
        @Max(value = 100, message = "maxIterations must be <= 100")
        Integer maxIterations,

        @Min(value = 1000, message = "maxTotalTokens must be >= 1000")
        Integer maxTotalTokens,

        @Min(value = 10, message = "maxDurationSeconds must be >= 10")
        @Max(value = 3600, message = "maxDurationSeconds must be <= 3600")
        Integer maxDurationSeconds,

        Boolean verifyCompletion,

        @Pattern(regexp = "^(true|false|on|off|none|low|medium|high)$",
                flags = Pattern.Flag.CASE_INSENSITIVE,
                message = "thinkMode must be one of: off, none, true, false, low, medium, high")
        String thinkMode,

        @Size(max = 128, message = "model must be at most 128 characters")
        @Pattern(regexp = "^[A-Za-z0-9._:/-]+$",
                message = "model contains invalid characters")
        String model
) {
}
