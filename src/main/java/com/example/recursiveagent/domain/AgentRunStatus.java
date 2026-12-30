package com.example.recursiveagent.domain;

public enum AgentRunStatus {
    QUEUED,
    RUNNING,
    VERIFYING,
    COMPLETED,
    FAILED,
    MAX_ITERATIONS_REACHED,
    TIMED_OUT,
    BUDGET_EXCEEDED,
    STUCK_IN_LOOP,
    CANCELLED;

    /** Returns true when a run has reached a final state and will execute no further iterations (used for SSE completion and cancel short-circuits). */
    public boolean isTerminal() {
        return this != QUEUED && this != RUNNING && this != VERIFYING;
    }
}
