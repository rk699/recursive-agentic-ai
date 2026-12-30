package com.example.recursiveagent.tool;

import com.example.recursiveagent.domain.AgentTaskItem;
import com.example.recursiveagent.repository.AgentTaskItemRepository;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class TaskChecklistTools {

    public static final String RUN_ID_CONTEXT_KEY = "runId";
    private static final Set<String> VALID_STATUSES = Set.of("PENDING", "IN_PROGRESS", "DONE", "BLOCKED");

    private final AgentTaskItemRepository repository;

    public TaskChecklistTools(AgentTaskItemRepository repository) {
        this.repository = repository;
    }

    /**
     * Creates or updates a checklist sub-task scoped strictly to the current runId injected via ToolContext.
     * Used by the agent to decompose multi-step tasks and give GoalVerifier explicit progress tracking.
     */
    @Tool(name = "upsertChecklistItem",
            description = "Create or update a sub-task item in the current run's checklist to track progress on complex multi-step goals.")
    @Transactional
    public String upsertChecklistItem(
            @ToolParam(description = "Short unique key for the sub-task, e.g. 'step-1'")
            String key,
            @ToolParam(description = "Clear description of the sub-task")
            String description,
            @ToolParam(description = "Status: PENDING, IN_PROGRESS, DONE, or BLOCKED")
            String status,
            @ToolParam(description = "Optional brief progress notes", required = false)
            String notes,
            ToolContext toolContext) {
        String runId = requireRunId(toolContext);
        if (key == null || key.isBlank() || key.length() > 64) {
            return "Error: key must be 1..64 characters";
        }
        String normalizedStatus = status == null ? "PENDING" : status.trim().toUpperCase();
        if (!VALID_STATUSES.contains(normalizedStatus)) {
            return "Error: invalid status '" + status + "'. Allowed: PENDING, IN_PROGRESS, DONE, BLOCKED";
        }
        AgentTaskItem item = repository.findByRunIdAndItemKey(runId, key.trim())
                .orElseGet(() -> {
                    AgentTaskItem created = new AgentTaskItem();
                    created.setRunId(runId);
                    created.setItemKey(key.trim());
                    return created;
                });
        item.setDescription(description == null || description.isBlank() ? item.getDescription() : description.trim());
        if (item.getDescription() == null || item.getDescription().isBlank()) {
            return "Error: description must not be blank";
        }
        item.setStatus(normalizedStatus);
        item.setNotes(notes);
        repository.save(item);
        return "Saved checklist item [" + item.getItemKey() + "] -> " + item.getStatus();
    }

    /**
     * Returns all checklist items and statuses belonging to the current run.
     * Used by the agent to recall progress after context compaction or verifier feedback.
     */
    @Tool(name = "getChecklist",
            description = "Retrieve all sub-task items and their statuses for the current run.")
    @Transactional(readOnly = true)
    public String getChecklist(ToolContext toolContext) {
        String runId = requireRunId(toolContext);
        List<AgentTaskItem> items = repository.findByRunIdOrderByIdAsc(runId);
        if (items.isEmpty()) {
            return "(checklist is empty)";
        }
        return items.stream()
                .map(i -> "- [" + i.getStatus() + "] " + i.getItemKey() + ": " + i.getDescription()
                        + (i.getNotes() != null && !i.getNotes().isBlank() ? " (" + i.getNotes() + ")" : ""))
                .collect(Collectors.joining("\n"));
    }

    /**
     * Extracts the authoritative runId from Spring AI's hidden ToolContext map.
     * Used so the LLM cannot spoof or mutate another run's checklist by passing a forged runId parameter.
     */
    private String requireRunId(ToolContext toolContext) {
        if (toolContext == null || toolContext.getContext() == null) {
            throw new IllegalStateException("Missing ToolContext runId");
        }
        Object raw = toolContext.getContext().get(RUN_ID_CONTEXT_KEY);
        if (!(raw instanceof String runId) || runId.isBlank()) {
            throw new IllegalStateException("Missing runId in ToolContext");
        }
        return runId;
    }
}
