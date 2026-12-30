package com.example.recursiveagent.agent;

import com.example.recursiveagent.tool.CalculatorTools;
import com.example.recursiveagent.tool.DateTimeTools;
import com.example.recursiveagent.tool.HttpFetchTools;
import com.example.recursiveagent.tool.TaskChecklistTools;
import com.example.recursiveagent.tool.WorkspaceFileTools;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Component
public class AgentToolRegistry {

    private final List<ToolCallback> toolCallbacks;
    private final List<String> toolNames;

    public AgentToolRegistry(WorkspaceFileTools workspaceFileTools,
                             CalculatorTools calculatorTools,
                             TaskChecklistTools taskChecklistTools,
                             DateTimeTools dateTimeTools,
                             ObjectProvider<HttpFetchTools> httpFetchToolsProvider) {
        List<Object> beans = new ArrayList<>();
        beans.add(workspaceFileTools);
        beans.add(calculatorTools);
        beans.add(taskChecklistTools);
        beans.add(dateTimeTools);
        HttpFetchTools httpTools = httpFetchToolsProvider.getIfAvailable();
        if (httpTools != null) {
            beans.add(httpTools);
        }
        ToolCallback[] callbacks = ToolCallbacks.from(beans.toArray());
        this.toolCallbacks = List.copyOf(Arrays.asList(callbacks));
        this.toolNames = this.toolCallbacks.stream()
                .map(cb -> cb.getToolDefinition().name())
                .sorted()
                .toList();
    }

    /**
     * Returns the immutable list of Spring AI ToolCallback definitions exposed to the LLM on every turn.
     * Used by RecursiveAgentOrchestrator when building OllamaChatOptions so the model knows which tools it can invoke.
     */
    public List<ToolCallback> getToolCallbacks() {
        return toolCallbacks;
    }

    /**
     * Returns the sorted list of registered tool names.
     * Used by the initial PLAN step log and GET /api/v1/health for transparent observability of enabled capabilities.
     */
    public List<String> getToolNames() {
        return toolNames;
    }
}
