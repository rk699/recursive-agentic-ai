package com.example.recursiveagent.agent;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class AgentRunControlRegistry {

    private final Map<String, AtomicBoolean> cancellationFlags = new ConcurrentHashMap<>();

    /**
     * Allocates and stores an AtomicBoolean cancellation flag for an actively executing run.
     * Used when orchestration begins so external cancel requests can signal the loop cleanly across threads.
     */
    public AtomicBoolean register(String runId) {
        AtomicBoolean flag = new AtomicBoolean(false);
        cancellationFlags.put(runId, flag);
        return flag;
    }

    /**
     * Flips the active run's cancellation flag to true if it is currently registered.
     * Used by AgentExecutionService.cancelRun to trigger cooperative cancellation at the next safe checkpoint.
     */
    public boolean requestCancel(String runId) {
        AtomicBoolean flag = cancellationFlags.get(runId);
        if (flag == null) {
            return false;
        }
        flag.set(true);
        return true;
    }

    /**
     * Checks whether cancellation has been requested for the given active run.
     * Used by callers or tests that need non-mutating visibility into a run's cancel state.
     */
    public boolean isCancellationRequested(String runId) {
        AtomicBoolean flag = cancellationFlags.get(runId);
        return flag != null && flag.get();
    }

    /**
     * Removes a finished run's cancellation flag from the registry map.
     * Used in the orchestrator's finally block to avoid leaking entries and keep activeRunCount accurate.
     */
    public void unregister(String runId) {
        cancellationFlags.remove(runId);
    }

    /**
     * Returns the count of currently executing agent runs.
     * Used by GET /api/v1/health for lightweight runtime capacity monitoring.
     */
    public int activeRunCount() {
        return cancellationFlags.size();
    }
}
