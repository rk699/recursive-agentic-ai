package com.example.recursiveagent.agent;

import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

public class LoopDetector {

    public enum Action {
        CONTINUE,
        NUDGE,
        ABORT
    }

    private final int maxConsecutiveIdenticalCalls;
    private String lastSignature;
    private int consecutiveCount;
    private boolean nudgedOnce;

    public LoopDetector(int maxConsecutiveIdenticalCalls) {
        this.maxConsecutiveIdenticalCalls = Math.max(1, maxConsecutiveIdenticalCalls);
    }

    /**
     * Evaluates a turn's tool-call batch against the previous batch signature to detect stuck loops.
     * Returns NUDGE on the first repeat threshold hit so the model can self-correct, and ABORT if it repeats again.
     */
    public Action observe(List<AssistantMessage.ToolCall> toolCalls) {
        if (toolCalls == null || toolCalls.isEmpty()) {
            reset();
            return Action.CONTINUE;
        }
        String signature = toolCalls.stream()
                .sorted(Comparator.comparing(tc -> tc.name() + "|" + normalize(tc.arguments())))
                .map(tc -> tc.name() + ":" + normalize(tc.arguments()))
                .collect(Collectors.joining("||"));

        if (signature.equals(lastSignature)) {
            consecutiveCount++;
        } else {
            lastSignature = signature;
            consecutiveCount = 1;
            nudgedOnce = false;
        }

        if (consecutiveCount >= maxConsecutiveIdenticalCalls) {
            if (!nudgedOnce) {
                nudgedOnce = true;
                return Action.NUDGE;
            }
            return Action.ABORT;
        }
        return Action.CONTINUE;
    }

    /**
     * Clears tracked call history and nudge state.
     * Used when the model produces a non-tool draft answer so subsequent turns after verifier feedback start fresh.
     */
    public void reset() {
        lastSignature = null;
        consecutiveCount = 0;
        nudgedOnce = false;
    }

    /**
     * Collapses whitespace in serialized tool arguments so formatting jitter cannot bypass duplicate detection.
     * Used when building deterministic loop signatures.
     */
    private String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replaceAll("\\s+", " ").trim();
    }
}
