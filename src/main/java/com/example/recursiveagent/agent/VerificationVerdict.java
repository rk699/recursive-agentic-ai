package com.example.recursiveagent.agent;

import java.util.List;

public record VerificationVerdict(
        boolean satisfied,
        double confidence,
        String feedback,
        List<String> missingItems,
        int promptTokens,
        int completionTokens,
        int totalTokens,
        boolean parseFailed
) {
    /**
     * Defensively normalizes nullable fields and clamps confidence into [0.0, 1.0].
     * Used so downstream orchestrator checks can rely on non-null collections/strings and bounded scores from LLM output.
     */
    public VerificationVerdict {
        missingItems = missingItems == null ? List.of() : List.copyOf(missingItems);
        feedback = feedback == null ? "" : feedback;
        confidence = Math.max(0.0, Math.min(1.0, confidence));
    }
}
