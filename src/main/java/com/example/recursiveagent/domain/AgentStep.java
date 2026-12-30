package com.example.recursiveagent.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "agent_steps", indexes = {
        @Index(name = "idx_agent_steps_run_id", columnList = "run_id")
})
public class AgentStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_id", length = 36, nullable = false, updatable = false)
    private String runId;

    @Column(nullable = false)
    private int iteration;

    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false)
    private AgentStepPhase phase;

    @Column(columnDefinition = "TEXT")
    private String reasoning;

    @Column(name = "tool_name", length = 128)
    private String toolName;

    @Column(name = "tool_arguments", columnDefinition = "TEXT")
    private String toolArguments;

    @Column(name = "tool_output", columnDefinition = "TEXT")
    private String toolOutput;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(name = "prompt_tokens", nullable = false)
    private int promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private int completionTokens;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** JPA lifecycle hook that stamps createdAt when a step row is persisted so the trace stays chronologically traceable. */
    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    /** Returns the auto-generated primary key used for strict chronological ordering of steps. */
    public Long getId() {
        return id;
    }

    /** Returns the parent AgentRun UUID that owns this step. */
    public String getRunId() {
        return runId;
    }

    /** Associates this step record with its parent AgentRun UUID. */
    public void setRunId(String runId) {
        this.runId = runId;
    }

    /** Returns the 1-based loop iteration number (0 for initial PLAN setup). */
    public int getIteration() {
        return iteration;
    }

    /** Sets the loop iteration number in which this step occurred. */
    public void setIteration(int iteration) {
        this.iteration = iteration;
    }

    /** Returns the execution phase (PLAN, ACT, OBSERVE, VERIFY, REFLECT, COMPLETE, ERROR). */
    public AgentStepPhase getPhase() {
        return phase;
    }

    /** Sets the execution phase so clients and UI can color-code and filter trace events. */
    public void setPhase(AgentStepPhase phase) {
        this.phase = phase;
    }

    /** Returns any model reasoning/thinking trace emitted during this step (when thinkMode is enabled). */
    public String getReasoning() {
        return reasoning;
    }

    /** Stores optional model reasoning/thinking text captured from AssistantMessage. */
    public void setReasoning(String reasoning) {
        this.reasoning = reasoning;
    }

    /** Returns the invoked tool name (or batch count) for ACT/OBSERVE steps. */
    public String getToolName() {
        return toolName;
    }

    /** Records which tool was called or returned output in this step. */
    public void setToolName(String toolName) {
        this.toolName = toolName;
    }

    /** Returns the serialized tool call arguments summary for ACT steps. */
    public String getToolArguments() {
        return toolArguments;
    }

    /** Records truncated tool call arguments for debugging and auditing. */
    public void setToolArguments(String toolArguments) {
        this.toolArguments = toolArguments;
    }

    /** Returns the (possibly truncated) tool output returned during OBSERVE steps. */
    public String getToolOutput() {
        return toolOutput;
    }

    /** Stores the observed result text produced by tool execution. */
    public void setToolOutput(String toolOutput) {
        this.toolOutput = toolOutput;
    }

    /** Returns the human-readable message, verifier verdict, reflection feedback, or final answer for this step. */
    public String getContent() {
        return content;
    }

    /** Sets the narrative content describing what happened in this step. */
    public void setContent(String content) {
        this.content = content;
    }

    /** Returns prompt tokens billed to this specific model turn. */
    public int getPromptTokens() {
        return promptTokens;
    }

    /** Sets prompt tokens consumed by this step. */
    public void setPromptTokens(int promptTokens) {
        this.promptTokens = promptTokens;
    }

    /** Returns completion tokens generated during this specific model turn. */
    public int getCompletionTokens() {
        return completionTokens;
    }

    /** Sets completion tokens generated in this step. */
    public void setCompletionTokens(int completionTokens) {
        this.completionTokens = completionTokens;
    }

    /** Returns elapsed wall-clock latency in milliseconds for the LLM or tool call. */
    public long getDurationMs() {
        return durationMs;
    }

    /** Records step execution latency in milliseconds for performance visibility. */
    public void setDurationMs(long durationMs) {
        this.durationMs = durationMs;
    }

    /** Returns the timestamp when this step was persisted. */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** Sets the creation timestamp of this step. */
    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
