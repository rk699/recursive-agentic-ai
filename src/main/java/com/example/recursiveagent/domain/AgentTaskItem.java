package com.example.recursiveagent.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(name = "agent_task_items",
        uniqueConstraints = @UniqueConstraint(name = "uk_run_item_key", columnNames = {"run_id", "item_key"}),
        indexes = @Index(name = "idx_agent_task_items_run_id", columnList = "run_id"))
public class AgentTaskItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_id", length = 36, nullable = false, updatable = false)
    private String runId;

    @Column(name = "item_key", length = 64, nullable = false)
    private String itemKey;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String description;

    @Column(length = 24, nullable = false)
    private String status;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** JPA lifecycle hook that refreshes updatedAt whenever a checklist item is created or updated. */
    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    /** Returns the auto-generated primary key of this checklist row. */
    public Long getId() {
        return id;
    }

    /** Returns the owning AgentRun UUID that scopes this checklist item. */
    public String getRunId() {
        return runId;
    }

    /** Sets the owning AgentRun UUID to isolate checklists across concurrent runs. */
    public void setRunId(String runId) {
        this.runId = runId;
    }

    /** Returns the short unique key identifying this sub-task within a run. */
    public String getItemKey() {
        return itemKey;
    }

    /** Sets the unique per-run sub-task key used for idempotent upserts. */
    public void setItemKey(String itemKey) {
        this.itemKey = itemKey;
    }

    /** Returns the human-readable description of this sub-task. */
    public String getDescription() {
        return description;
    }

    /** Sets the sub-task description. */
    public void setDescription(String description) {
        this.description = description;
    }

    /** Returns the current sub-task status (PENDING, IN_PROGRESS, DONE, or BLOCKED). */
    public String getStatus() {
        return status;
    }

    /** Sets the validated sub-task status. */
    public void setStatus(String status) {
        this.status = status;
    }

    /** Returns optional progress notes attached by the agent. */
    public String getNotes() {
        return notes;
    }

    /** Sets optional progress notes for this sub-task. */
    public void setNotes(String notes) {
        this.notes = notes;
    }

    /** Returns the timestamp when this checklist item was last modified. */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Sets the last-updated timestamp for this checklist item. */
    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
