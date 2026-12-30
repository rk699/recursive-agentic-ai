package com.example.recursiveagent.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

@Validated
@ConfigurationProperties(prefix = "agent")
public class AgentProperties {

    @Valid
    @NotNull
    private Defaults defaults = new Defaults();

    @Valid
    @NotNull
    private Executor executor = new Executor();

    @Valid
    @NotNull
    private Workspace workspace = new Workspace();

    @Valid
    @NotNull
    private Tools tools = new Tools();

    /** Returns default guardrail and model settings bound from agent.defaults.*. */
    public Defaults getDefaults() {
        return defaults;
    }

    /** Sets default guardrail and model settings during configuration binding. */
    public void setDefaults(Defaults defaults) {
        this.defaults = defaults;
    }

    /** Returns bounded async thread pool settings bound from agent.executor.*. */
    public Executor getExecutor() {
        return executor;
    }

    /** Sets async thread pool settings during configuration binding. */
    public void setExecutor(Executor executor) {
        this.executor = executor;
    }

    /** Returns sandboxed workspace tool settings bound from agent.workspace.*. */
    public Workspace getWorkspace() {
        return workspace;
    }

    /** Sets sandboxed workspace tool settings during configuration binding. */
    public void setWorkspace(Workspace workspace) {
        this.workspace = workspace;
    }

    /** Returns optional tool feature settings bound from agent.tools.*. */
    public Tools getTools() {
        return tools;
    }

    /** Sets optional tool feature settings during configuration binding. */
    public void setTools(Tools tools) {
        this.tools = tools;
    }

    public static class Defaults {

        @Min(1)
        @Max(100)
        private int maxIterations = 12;

        @Min(1)
        @Max(100)
        private int hardMaxIterations = 25;

        @Min(1)
        @Max(10)
        private int maxVerificationAttempts = 4;

        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private double minVerificationConfidence = 0.75;

        @Min(10)
        @Max(3600)
        private int maxDurationSeconds = 300;

        @Min(1000)
        private int maxTotalTokens = 60000;

        @Min(1)
        @Max(10)
        private int maxConsecutiveIdenticalCalls = 2;

        @NotBlank
        /** Returns the default Ollama think mode ('off' omits the think flag for non-thinking models like llama3.2:latest). */
        private String thinkMode = "off";

        @DecimalMin("0.0")
        @DecimalMax("2.0")
        private double temperature = 0.2;

        @Min(1024)
        @Max(131072)
        private int numCtx = 8192;

        @Min(500)
        @Max(50000)
        private int maxToolOutputChars = 8000;

        @Min(1)
        @Max(5)
        private int retryMaxAttempts = 3;

        @Min(100)
        private long retryInitialBackoffMs = 500L;

        @Min(200)
        private long retryMaxBackoffMs = 4000L;

        private boolean verifyCompletion = true;

        @Min(6)
        @Max(200)
        private int maxContextMessages = 24;

        /** Returns the default maximum loop iterations when omitted in a request. */
        public int getMaxIterations() {
            return maxIterations;
        }

        /** Sets the default maximum loop iterations. */
        public void setMaxIterations(int maxIterations) {
            this.maxIterations = maxIterations;
        }

        /** Returns the server-enforced ceiling capping client-supplied maxIterations. */
        public int getHardMaxIterations() {
            return hardMaxIterations;
        }

        /** Sets the server-enforced hard cap on loop iterations. */
        public void setHardMaxIterations(int hardMaxIterations) {
            this.hardMaxIterations = hardMaxIterations;
        }

        /** Returns how many times GoalVerifier may reject and re-enter the loop per run. */
        public int getMaxVerificationAttempts() {
            return maxVerificationAttempts;
        }

        /** Sets the cap on critic verification attempts per run. */
        public void setMaxVerificationAttempts(int maxVerificationAttempts) {
            this.maxVerificationAttempts = maxVerificationAttempts;
        }

        /** Returns the minimum verifier confidence (0.0-1.0) required to accept completion. */
        public double getMinVerificationConfidence() {
            return minVerificationConfidence;
        }

        /** Sets the minimum verifier confidence required to complete a run. */
        public void setMinVerificationConfidence(double minVerificationConfidence) {
            this.minVerificationConfidence = minVerificationConfidence;
        }

        /** Returns the default wall-clock timeout in seconds before TIMED_OUT. */
        public int getMaxDurationSeconds() {
            return maxDurationSeconds;
        }

        /** Sets the default wall-clock timeout in seconds. */
        public void setMaxDurationSeconds(int maxDurationSeconds) {
            this.maxDurationSeconds = maxDurationSeconds;
        }

        /** Returns the default cumulative token budget before BUDGET_EXCEEDED. */
        public int getMaxTotalTokens() {
            return maxTotalTokens;
        }

        /** Sets the default cumulative token budget. */
        public void setMaxTotalTokens(int maxTotalTokens) {
            this.maxTotalTokens = maxTotalTokens;
        }

        /** Returns how many consecutive identical tool calls trigger LoopDetector nudge/abort. */
        public int getMaxConsecutiveIdenticalCalls() {
            return maxConsecutiveIdenticalCalls;
        }

        /** Sets the consecutive identical tool-call threshold for loop detection. */
        public void setMaxConsecutiveIdenticalCalls(int maxConsecutiveIdenticalCalls) {
            this.maxConsecutiveIdenticalCalls = maxConsecutiveIdenticalCalls;
        }

        /** Returns the default Ollama think mode ('off' omits the think flag for non-thinking models like llama3.2:latest). */
        public String getThinkMode() {
            return thinkMode;
        }

        /** Sets the default Ollama think mode applied when omitted in requests. */
        public void setThinkMode(String thinkMode) {
            this.thinkMode = thinkMode;
        }

        /** Returns the default sampling temperature used for agent reasoning turns. */
        public double getTemperature() {
            return temperature;
        }

        /** Sets the default sampling temperature for agent turns. */
        public void setTemperature(double temperature) {
            this.temperature = temperature;
        }

        /** Returns the Ollama context window size (num_ctx) passed to agent and verifier turns. */
        public int getNumCtx() {
            return numCtx;
        }

        /** Sets the Ollama context window size (num_ctx). */
        public void setNumCtx(int numCtx) {
            this.numCtx = numCtx;
        }

        /** Returns the character limit applied to tool output before storing in history/DB. */
        public int getMaxToolOutputChars() {
            return maxToolOutputChars;
        }

        /** Sets the max tool output characters to prevent context window overflow. */
        public void setMaxToolOutputChars(int maxToolOutputChars) {
            this.maxToolOutputChars = maxToolOutputChars;
        }

        /** Returns the max attempts for transient Ollama retries in OllamaRetrySupport. */
        public int getRetryMaxAttempts() {
            return retryMaxAttempts;
        }

        /** Sets the max retry attempts for transient Ollama failures. */
        public void setRetryMaxAttempts(int retryMaxAttempts) {
            this.retryMaxAttempts = retryMaxAttempts;
        }

        /** Returns the initial exponential backoff delay in milliseconds before retrying Ollama. */
        public long getRetryInitialBackoffMs() {
            return retryInitialBackoffMs;
        }

        /** Sets the initial retry backoff delay in milliseconds. */
        public void setRetryInitialBackoffMs(long retryInitialBackoffMs) {
            this.retryInitialBackoffMs = retryInitialBackoffMs;
        }

        /** Returns the upper cap on exponential retry backoff delay in milliseconds. */
        public long getRetryMaxBackoffMs() {
            return retryMaxBackoffMs;
        }

        /** Sets the maximum retry backoff delay in milliseconds. */
        public void setRetryMaxBackoffMs(long retryMaxBackoffMs) {
            this.retryMaxBackoffMs = retryMaxBackoffMs;
        }

        /** Returns whether GoalVerifier critic checks are enabled by default. */
        public boolean isVerifyCompletion() {
            return verifyCompletion;
        }

        /** Enables or disables GoalVerifier critic checks by default. */
        public void setVerifyCompletion(boolean verifyCompletion) {
            this.verifyCompletion = verifyCompletion;
        }

        /** Returns the maximum message count retained in each compacted prompt window. */
        public int getMaxContextMessages() {
            return maxContextMessages;
        }

        /** Sets the maximum message count retained before compacting history. */
        public void setMaxContextMessages(int maxContextMessages) {
            this.maxContextMessages = maxContextMessages;
        }
    }

    public static class Executor {

        @Min(1)
        @Max(64)
        private int corePoolSize = 4;

        @Min(1)
        @Max(128)
        private int maxPoolSize = 8;

        @Min(0)
        @Max(1000)
        private int queueCapacity = 50;

        @Min(1)
        @Max(120)
        private int awaitTerminationSeconds = 30;

        /** Returns core worker thread count for agentExecutor. */
        public int getCorePoolSize() {
            return corePoolSize;
        }

        /** Sets core worker thread count for agentExecutor. */
        public void setCorePoolSize(int corePoolSize) {
            this.corePoolSize = corePoolSize;
        }

        /** Returns max worker thread count for agentExecutor under burst load. */
        public int getMaxPoolSize() {
            return maxPoolSize;
        }

        /** Sets max worker thread count for agentExecutor. */
        public void setMaxPoolSize(int maxPoolSize) {
            this.maxPoolSize = maxPoolSize;
        }

        /** Returns the bounded queue capacity for queued async runs before rejection. */
        public int getQueueCapacity() {
            return queueCapacity;
        }

        /** Sets the bounded queue capacity for agentExecutor. */
        public void setQueueCapacity(int queueCapacity) {
            this.queueCapacity = queueCapacity;
        }

        /** Returns graceful shutdown wait time in seconds for in-flight runs. */
        public int getAwaitTerminationSeconds() {
            return awaitTerminationSeconds;
        }

        /** Sets graceful shutdown wait time in seconds for agentExecutor. */
        public void setAwaitTerminationSeconds(int awaitTerminationSeconds) {
            this.awaitTerminationSeconds = awaitTerminationSeconds;
        }
    }

    public static class Workspace {

        @NotBlank
        private String root = "./workspace";

        @Min(1024)
        @Max(5242880)
        private int maxFileBytes = 262144;

        @Min(1)
        @Max(500)
        private int maxSearchResults = 50;

        /** Returns the filesystem directory that jails WorkspaceFileTools operations. */
        public String getRoot() {
            return root;
        }

        /** Sets the root directory for WorkspaceFileTools sandboxing. */
        public void setRoot(String root) {
            this.root = root;
        }

        /** Returns max UTF-8 file size in bytes allowed for workspace read/write/search. */
        public int getMaxFileBytes() {
            return maxFileBytes;
        }

        /** Sets max allowed file size in bytes inside the workspace. */
        public void setMaxFileBytes(int maxFileBytes) {
            this.maxFileBytes = maxFileBytes;
        }

        /** Returns max search hit lines returned by searchWorkspaceFiles. */
        public int getMaxSearchResults() {
            return maxSearchResults;
        }

        /** Sets max search hit lines returned by searchWorkspaceFiles. */
        public void setMaxSearchResults(int maxSearchResults) {
            this.maxSearchResults = maxSearchResults;
        }
    }

    public static class Tools {

        @Valid
        @NotNull
        private Http http = new Http();

        /** Returns configuration for the optional SSRF-guarded HTTP fetch tool. */
        public Http getHttp() {
            return http;
        }

        /** Sets configuration for the optional HTTP fetch tool. */
        public void setHttp(Http http) {
            this.http = http;
        }
    }

    public static class Http {

        private boolean enabled = false;

        private List<String> allowedHosts = new ArrayList<>();

        @Min(1)
        @Max(60)
        private int timeoutSeconds = 10;

        @Min(1024)
        @Max(1048576)
        private int maxResponseBytes = 65536;

        /** Indicates whether HttpFetchTools is registered (false by default for SSRF safety). */
        public boolean isEnabled() {
            return enabled;
        }

        /** Enables or disables registration of HttpFetchTools. */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /** Returns exact hostnames permitted for outbound HttpFetchTools GET calls. */
        public List<String> getAllowedHosts() {
            return allowedHosts;
        }

        /** Sets the exact hostname allowlist for HttpFetchTools. */
        public void setAllowedHosts(List<String> allowedHosts) {
            this.allowedHosts = allowedHosts;
        }

        /** Returns connect/request timeout in seconds for HttpFetchTools. */
        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        /** Sets connect/request timeout in seconds for HttpFetchTools. */
        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }

        /** Returns max response body bytes read by HttpFetchTools to guard memory and context. */
        public int getMaxResponseBytes() {
            return maxResponseBytes;
        }

        /** Sets max response body bytes read by HttpFetchTools. */
        public void setMaxResponseBytes(int maxResponseBytes) {
            this.maxResponseBytes = maxResponseBytes;
        }
    }
}
