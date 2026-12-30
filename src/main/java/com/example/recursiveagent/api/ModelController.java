package com.example.recursiveagent.api;

import com.example.recursiveagent.api.dto.ModelsResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

@RestController
@RequestMapping("/api/v1/models")
public class ModelController {

    private final String ollamaBaseUrl;
    private final String defaultModel;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public ModelController(
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String ollamaBaseUrl,
            @Value("${spring.ai.ollama.chat.options.model:${spring.ai.ollama.chat.model:llama3.2:latest}}") String defaultModel,
            ObjectMapper objectMapper) {
        this.ollamaBaseUrl = ollamaBaseUrl.endsWith("/")
                ? ollamaBaseUrl.substring(0, ollamaBaseUrl.length() - 1)
                : ollamaBaseUrl;
        this.defaultModel = defaultModel;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    /**
     * Queries local Ollama (/api/tags) and returns the configured default plus all installed model names.
     * Used by the UI model switcher so users can toggle between pulled models at runtime without restarting.
     */
    @GetMapping
    public ModelsResponse listModels() {
        List<String> discovered = fetchOllamaModels();
        boolean reachable = discovered != null;
        Set<String> merged = new LinkedHashSet<>();
        if (defaultModel != null && !defaultModel.isBlank()) {
            merged.add(defaultModel);
        }
        if (discovered != null) {
            merged.addAll(new TreeSet<>(discovered));
        }
        return new ModelsResponse(defaultModel, new ArrayList<>(merged), reachable);
    }

    /**
     * Fetches installed model tags from Ollama's GET /api/tags endpoint with a 2-second timeout.
     * Returns null when Ollama is unreachable or returns malformed data so the endpoint still exposes defaultModel cleanly.
     */
    private List<String> fetchOllamaModels() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(ollamaBaseUrl + "/api/tags"))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 400) {
                return null;
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode modelsNode = root.path("models");
            List<String> names = new ArrayList<>();
            if (modelsNode.isArray()) {
                for (JsonNode entry : modelsNode) {
                    String name = entry.path("name").asString("");
                    if (!name.isBlank()) {
                        names.add(name.trim());
                    }
                }
            }
            return names;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
