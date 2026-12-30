package com.example.recursiveagent.api;

import com.example.recursiveagent.config.RequestCorrelationFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * Maps ResourceNotFoundException to a structured HTTP 404 RFC 7807 ProblemDetail response.
     * Used when callers query, stream, or cancel a runId that does not exist in the database.
     */
    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail handleNotFound(ResourceNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setTitle("Resource Not Found");
        problem.setType(URI.create("urn:recursive-agent:error:not-found"));
        attachMetadata(problem);
        return problem;
    }

    /**
     * Maps Jakarta Bean Validation failures to HTTP 400 ProblemDetail with a per-field 'errors' map.
     * Used so invalid API payloads return clear, machine-readable field feedback immediately.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError err : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(err.getField(), err.getDefaultMessage());
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed");
        problem.setTitle("Invalid Request");
        problem.setType(URI.create("urn:recursive-agent:error:validation"));
        problem.setProperty("errors", fieldErrors);
        attachMetadata(problem);
        return problem;
    }

    /**
     * Maps IllegalArgumentException to HTTP 400 ProblemDetail for malformed caller arguments.
     * Used to distinguish client input errors from server faults.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setTitle("Bad Request");
        problem.setType(URI.create("urn:recursive-agent:error:bad-request"));
        attachMetadata(problem);
        return problem;
    }

    /**
     * Catches any unhandled exception, logs full details server-side, and returns a safe generic HTTP 500 ProblemDetail.
     * Used to avoid leaking stack traces or internal infrastructure details to API clients.
     */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled API exception: {}", ex.getMessage(), ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected internal error occurred");
        problem.setTitle("Internal Server Error");
        problem.setType(URI.create("urn:recursive-agent:error:internal"));
        attachMetadata(problem);
        return problem;
    }

    /**
     * Attaches UTC timestamp and X-Request-Id (from MDC) to every ProblemDetail error response.
     * Used so clients and operators can correlate failed HTTP responses with server logs.
     */
    private void attachMetadata(ProblemDetail problem) {
        problem.setProperty("timestamp", Instant.now().toString());
        String reqId = MDC.get(RequestCorrelationFilter.MDC_REQUEST_ID);
        if (reqId != null) {
            problem.setProperty("requestId", reqId);
        }
    }
}
