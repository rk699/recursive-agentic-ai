package com.example.recursiveagent.api;

import com.example.recursiveagent.agent.AgentRunControlRegistry;
import com.example.recursiveagent.agent.AgentToolRegistry;
import com.example.recursiveagent.api.dto.HealthResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;

@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    private final String ollamaBaseUrl;
    private final String model;
    private final AgentRunControlRegistry controlRegistry;
    private final AgentToolRegistry toolRegistry;
    private final HttpClient httpClient;

    public HealthController(
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String ollamaBaseUrl,
            @Value("${spring.ai.ollama.chat.options.model:${spring.ai.ollama.chat.model:llama3.2:latest}}") String model,
            AgentRunControlRegistry controlRegistry,
            AgentToolRegistry toolRegistry) {
        this.ollamaBaseUrl = ollamaBaseUrl.endsWith("/")
                ? ollamaBaseUrl.substring(0, ollamaBaseUrl.length() - 1)
                : ollamaBaseUrl;
        this.model = model;
        this.controlRegistry = controlRegistry;
        this.toolRegistry = toolRegistry;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    /**
     * Reports service readiness (UP/DEGRADED), local Ollama reachability, active model, active run count, and enabled tool names.
     * Used for health monitoring and quick diagnostics when Actuator is not included.
     */
    @GetMapping
    public HealthResponse health() {
        boolean reachable = probeOllama();
        String overall = reachable ? "UP" : "DEGRADED";
        return new HealthResponse(
                overall,
                reachable,
                ollamaBaseUrl,
                model,
                controlRegistry.activeRunCount(),
                toolRegistry.getToolNames(),
                Instant.now()
        );
    }

    /**
     * Performs a lightweight HTTP GET to Ollama's /api/tags endpoint with a 2-second timeout.
     * Used by /api/v1/health to confirm the local model server is reachable before submitting tasks.
     */
    private boolean probeOllama() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(ollamaBaseUrl + "/api/tags"))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() >= 200 && response.statusCode() < 400;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
