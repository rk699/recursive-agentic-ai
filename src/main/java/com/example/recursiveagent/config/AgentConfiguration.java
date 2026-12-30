package com.example.recursiveagent.config;

import org.slf4j.MDC;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;
import java.util.concurrent.Executor;

@Configuration
public class AgentConfiguration {

    /**
     * Creates the Spring AI ToolCallingManager bean used by the orchestrator to resolve and invoke @Tool methods.
     * Configured with alwaysThrow=false so tool exceptions become readable text observations for the LLM to self-correct,
     * plus hard per-tool (12) and total (40) call caps to guard against runaway tool usage.
     */
    @Bean
    public ToolCallingManager toolCallingManager() {
        return ToolCallingManager.builder()
                .toolExecutionExceptionProcessor(new DefaultToolExecutionExceptionProcessor(false))
                .maxCallsPerTool(12)
                .maxTotalToolCalls(40)
                .build();
    }

    /**
     * Builds the bounded worker thread pool for asynchronous recursive agent runs (POST /api/v1/agent/runs).
     * Used so slow Ollama/tool loops never block servlet HTTP threads, while enforcing queue bounds, graceful shutdown,
     * and MDC logging context propagation across threads.
     */
    @Bean(name = "agentExecutor")
    public Executor agentExecutor(AgentProperties properties) {
        AgentProperties.Executor cfg = properties.getExecutor();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cfg.getCorePoolSize());
        executor.setMaxPoolSize(cfg.getMaxPoolSize());
        executor.setQueueCapacity(cfg.getQueueCapacity());
        executor.setThreadNamePrefix("agent-worker-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(cfg.getAwaitTerminationSeconds());
        executor.setTaskDecorator(mdcTaskDecorator());
        executor.initialize();
        return executor;
    }

    /**
     * Creates a TaskDecorator that copies the submitting thread's SLF4J MDC map onto worker threads and restores it afterward.
     * Used so log lines emitted during async agent execution retain the originating HTTP requestId for end-to-end tracing.
     */
    private TaskDecorator mdcTaskDecorator() {
        return runnable -> {
            Map<String, String> callerContext = MDC.getCopyOfContextMap();
            return () -> {
                Map<String, String> previous = MDC.getCopyOfContextMap();
                try {
                    if (callerContext != null) {
                        MDC.setContextMap(callerContext);
                    } else {
                        MDC.clear();
                    }
                    runnable.run();
                } finally {
                    if (previous != null) {
                        MDC.setContextMap(previous);
                    } else {
                        MDC.clear();
                    }
                }
            };
        };
    }
}
