package com.example.recursiveagent.api;

/**
 * Domain exception thrown when a requested AgentRun ID does not exist in persistence.
 * Used by AgentExecutionService and translated to HTTP 404 ProblemDetail by GlobalExceptionHandler.
 */
public class ResourceNotFoundException extends RuntimeException {

    /** Constructs the exception with a diagnostic message describing the missing resource. */
    public ResourceNotFoundException(String message) {
        super(message);
    }
}
