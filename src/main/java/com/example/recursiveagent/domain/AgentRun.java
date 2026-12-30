package com.example.recursiveagent.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "agent_runs", indexes = {
        @Index(name = "idx_agent_runs_status", columnList = "status"),
        @Index(name = "idx_agent_runs_created_at", columnList = "created_at")
})
public class AgentRun {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String goal;

    @Column(name = "acceptance_criteria", columnDefinition = "TEXT")
    private String acceptanceCriteria;

    @Enumerated(EnumType.STRING)
    @Column(length = 32, nullable = false)
    private AgentRunStatus status;

    @Column(name = "final_answer", columnDefinition = "TEXT")
    private String finalAnswer;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "iteration_count", nullable = false)
    private int iterationCount;

    @Column(name = "max_iterations", nullable = false)
    private int maxIterations;

    @Column(name = "verification_attempts", nullable = false)
    private int verificationAttempts;

    @Column(name = "verify_completion", nullable = false)
    private boolean verifyCompletion;

    @Column(name = "think_mode", length = 16, nullable = false)
    private String thinkMode;

    @Column(name = "max_total_tokens", nullable = false)
    private int maxTotalTokens;

    @Column(name = "max_duration_seconds", nullable = false)
    private int maxDurationSeconds;

    @Column(name = "prompt_tokens", nullable = false)
    private long promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private long completionTokens;

    @Column(name = "total_tokens", nullable = false)
    private long totalTokens;

    @Column(name = "model_name", length = 128)
    private String modelName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    /** JPA lifecycle hook that stamps createdAt and updatedAt on initial insert so run timelines are auditable. */
    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    /** JPA lifecycle hook that refreshes updatedAt before each update to track when the run last progressed. */
    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    /** Accumulates prompt, completion, and total tokens safely (falling back to prompt + completion if total is absent) to enforce the per-run token budget. */
    public void addTokenUsage(long prompt, long completion, long total) {
        this.promptTokens += Math.max(0, prompt);
        this.completionTokens += Math.max(0, completion);
        long computedTotal = total > 0 ? total : Math.max(0, prompt) + Math.max(0, completion);
        this.totalTokens += computedTotal;
    }

    /** Returns the unique UUID identifying this run. */
    public String getId() {
        return id;
    }

    /** Sets the unique UUID for this run before persistence. */
    public void setId(String id) {
        this.id = id;
    }

    /** Returns the user's task goal prompt for orchestration and verification. */
    public String getGoal() {
        return goal;
    }

    /** Sets the user's task goal prompt. */
    public void setGoal(String goal) {
        this.goal = goal;
    }

    /** Returns the optional acceptance criteria evaluated by GoalVerifier. */
    public String getAcceptanceCriteria() {
        return acceptanceCriteria;
    }

    /** Sets the optional acceptance criteria for completion verification. */
    public void setAcceptanceCriteria(String acceptanceCriteria) {
        this.acceptanceCriteria = acceptanceCriteria;
    }

    /** Returns the current lifecycle status used by polling clients, SSE, and cancellation checks. */
    public AgentRunStatus getStatus() {
        return status;
    }

    /** Updates the run lifecycle status as it transitions between QUEUED, RUNNING, VERIFYING, and terminal states. */
    public void setStatus(AgentRunStatus status) {
        this.status = status;
    }

    /** Returns the final (or latest draft) answer produced by the agent. */
    public String getFinalAnswer() {
        return finalAnswer;
    }

    /** Stores the final (or latest draft) answer when a run concludes. */
    public void setFinalAnswer(String finalAnswer) {
        this.finalAnswer = finalAnswer;
    }

    /** Returns the failure or stop reason when a run does not end in COMPLETED. */
    public String getErrorMessage() {
        return errorMessage;
    }

    /** Records the failure, timeout, budget, loop, or cancellation reason for diagnostics. */
    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    /** Returns how many LLM loop iterations have started for this run. */
    public int getIterationCount() {
        return iterationCount;
    }

    /** Updates the persisted iteration counter before each LLM call. */
    public void setIterationCount(int iterationCount) {
        this.iterationCount = iterationCount;
    }

    /** Returns the effective maximum loop iterations enforced for this run. */
    public int getMaxIterations() {
        return maxIterations;
    }

    /** Sets the effective maximum iterations after applying the server hard cap. */
    public void setMaxIterations(int maxIterations) {
        this.maxIterations = maxIterations;
    }

    /** Returns how many times GoalVerifier has evaluated draft answers for this run. */
    public int getVerificationAttempts() {
        return verificationAttempts;
    }

    /** Increments/stores the number of critic verification attempts executed. */
    public void setVerificationAttempts(int verificationAttempts) {
        this.verificationAttempts = verificationAttempts;
    }

    /** Indicates whether the GoalVerifier critic gate runs before accepting a final answer. */
    public boolean isVerifyCompletion() {
        return verifyCompletion;
    }

    /** Enables or disables the GoalVerifier critic gate for this run. */
    public void setVerifyCompletion(boolean verifyCompletion) {
        this.verifyCompletion = verifyCompletion;
    }

    /** Returns the Ollama thinking-mode setting applied to each turn (false, true, low, medium, high). */
    public String getThinkMode() {
        return thinkMode;
    }

    /** Sets the Ollama thinking-mode flag persisted for reproducibility. */
    public void setThinkMode(String thinkMode) {
        this.thinkMode = thinkMode;
    }

    /** Returns the maximum cumulative token budget allowed for this run. */
    public int getMaxTotalTokens() {
        return maxTotalTokens;
    }

    /** Sets the cumulative token budget guard for this run. */
    public void setMaxTotalTokens(int maxTotalTokens) {
        this.maxTotalTokens = maxTotalTokens;
    }

    /** Returns the maximum wall-clock duration in seconds before timing out. */
    public int getMaxDurationSeconds() {
        return maxDurationSeconds;
    }

    /** Sets the wall-clock timeout in seconds for this run. */
    public void setMaxDurationSeconds(int maxDurationSeconds) {
        this.maxDurationSeconds = maxDurationSeconds;
    }

    /** Returns cumulative input/prompt tokens consumed across agent and verifier turns. */
    public long getPromptTokens() {
        return promptTokens;
    }

    /** Sets cumulative prompt tokens consumed by this run. */
    public void setPromptTokens(long promptTokens) {
        this.promptTokens = promptTokens;
    }

    /** Returns cumulative output/completion tokens generated across agent and verifier turns. */
    public long getCompletionTokens() {
        return completionTokens;
    }

    /** Sets cumulative completion tokens generated by this run. */
    public void setCompletionTokens(long completionTokens) {
        this.completionTokens = completionTokens;
    }

    /** Returns cumulative total tokens compared against maxTotalTokens. */
    public long getTotalTokens() {
        return totalTokens;
    }

    /** Sets cumulative total tokens consumed by this run. */
    public void setTotalTokens(long totalTokens) {
        this.totalTokens = totalTokens;
    }

    /** Returns the resolved Ollama model name used to execute this run. */
    public String getModelName() {
        return modelName;
    }

    /** Records the resolved Ollama model name for auditability. */
    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    /** Returns the UTC timestamp when the run was queued/created. */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** Sets the creation timestamp of this run. */
    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    /** Returns the timestamp when the run record was last modified. */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Sets the last-updated timestamp of this run. */
    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    /** Returns the timestamp when the run reached a terminal state, or null if still active. */
    public Instant getCompletedAt() {
        return completedAt;
    }

    /** Stamps the completion timestamp once the run finishes or stops. */
    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }
}
