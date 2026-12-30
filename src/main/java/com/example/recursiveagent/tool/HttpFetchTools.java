package com.example.recursiveagent.tool;

import com.example.recursiveagent.config.AgentProperties;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(prefix = "agent.tools.http", name = "enabled", havingValue = "true")
public class HttpFetchTools {

    private final Set<String> allowedHosts;
    private final int maxResponseBytes;
    private final Duration timeout;
    private final HttpClient httpClient;

    public HttpFetchTools(AgentProperties properties) {
        AgentProperties.Http cfg = properties.getTools().getHttp();
        this.allowedHosts = cfg.getAllowedHosts().stream()
                .filter(h -> h != null && !h.isBlank())
                .map(h -> h.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        this.maxResponseBytes = cfg.getMaxResponseBytes();
        this.timeout = Duration.ofSeconds(cfg.getTimeoutSeconds());
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(this.timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Performs a size-capped, non-redirecting HTTP GET request after enforcing scheme, host allowlist, and non-private IP checks.
     * Disabled by default and strictly guarded to prevent SSRF attacks if outbound fetching is enabled in production.
     */
    @Tool(name = "httpGet",
            description = "Perform a safe HTTP GET request to an allowlisted host and return the text response body.")
    public String httpGet(
            @ToolParam(description = "Full http:// or https:// URL on an allowlisted host")
            String url) {
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                return "Error: only http/https schemes are permitted";
            }
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (host.isEmpty() || !allowedHosts.contains(host)) {
                return "Error: host '" + host + "' is not in agent.tools.http.allowed-hosts";
            }
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                        || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                        || address.isMulticastAddress()) {
                    return "Error: target resolves to a disallowed private/local address";
                }
            }
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(timeout)
                    .header("User-Agent", "RecursiveAgenticAI/1.0")
                    .GET()
                    .build();
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] body;
            try (InputStream in = response.body()) {
                body = in.readNBytes(maxResponseBytes);
            }
            String text = new String(body, StandardCharsets.UTF_8);
            return "HTTP " + response.statusCode() + "\n" + text;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Error: request interrupted";
        } catch (IOException | IllegalArgumentException e) {
            return "Error fetching URL: " + e.getMessage();
        }
    }
}
