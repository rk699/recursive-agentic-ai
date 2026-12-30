package com.example.recursiveagent.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public final class OllamaRetrySupport {

    private static final Logger log = LoggerFactory.getLogger(OllamaRetrySupport.class);

    private OllamaRetrySupport() {
    }

    /**
     * Executes an Ollama call with bounded exponential backoff retries while checking the run's cancel flag before each retry.
     * Used so transient local HTTP hiccups or busy model reloads recover automatically without wasting user runs.
     */
    public static <T> T executeWithRetry(Supplier<T> operation,
                                         int maxAttempts,
                                         long initialBackoffMs,
                                         long maxBackoffMs,
                                         AtomicBoolean cancelled) {
        int attempts = Math.max(1, maxAttempts);
        long backoffMs = Math.max(50L, initialBackoffMs);
        RuntimeException lastError = null;

        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (cancelled.get()) {
                throw new CancellationException("Run cancelled before Ollama call");
            }
            try {
                return operation.get();
            } catch (RuntimeException ex) {
                lastError = ex;
                if (attempt == attempts || !isTransient(ex)) {
                    throw ex;
                }
                log.warn("Transient Ollama failure on attempt {}/{}: {}. Retrying in {}ms",
                        attempt, attempts, ex.getMessage(), backoffMs);
                sleepInterruptibly(backoffMs, cancelled);
                backoffMs = Math.min(maxBackoffMs, backoffMs * 2);
            }
        }
        throw lastError;
    }

    /**
     * Walks the exception cause chain to classify network errors, timeouts, 408, 429, and 5xx HTTP errors as retryable.
     * Used so non-transient programming/validation errors fail fast instead of stalling on pointless retries.
     */
    static boolean isTransient(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof RestClientResponseException httpEx) {
                int status = httpEx.getStatusCode().value();
                return status == 408 || status == 429 || status >= 500;
            }
            if (cursor instanceof ResourceAccessException
                    || cursor instanceof SocketTimeoutException
                    || cursor instanceof ConnectException
                    || cursor instanceof IOException) {
                return true;
            }
            if (cursor instanceof RestClientException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    /**
     * Sleeps for durationMs in 100ms increments while polling the cancellation flag and preserving thread interrupts.
     * Used so cancelling a run aborts retry backoff quickly instead of waiting out the full delay.
     */
    private static void sleepInterruptibly(long durationMs, AtomicBoolean cancelled) {
        long deadline = System.currentTimeMillis() + durationMs;
        while (System.currentTimeMillis() < deadline) {
            if (cancelled.get()) {
                throw new CancellationException("Run cancelled during retry backoff");
            }
            long remaining = Math.min(100L, deadline - System.currentTimeMillis());
            if (remaining <= 0) {
                break;
            }
            try {
                Thread.sleep(remaining);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new CancellationException("Interrupted during retry backoff");
            }
        }
    }
}
