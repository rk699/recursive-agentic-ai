# Recursive Agentic AI (Spring Boot 4.2.1 + Spring AI 2.1.1 + Local Ollama)

Production-grade recursive Agentic AI service built with **Spring Boot 4.2.1**, **Spring AI 2.1.1**, **Java 21**, and your local **Ollama (`llama3.2:latest`)** model.

It runs an autonomous **Plan → Act → Observe → Reflect → Verify** loop recursively until the task and acceptance criteria are actually satisfied—or a strict production guardrail terminates the run cleanly.

---

## Table of Contents

1. [Why This Architecture Is Used](#why-this-architecture-is-used)
2. [Actual End-to-End Flow](#actual-end-to-end-flow)
3. [Sequential Data Flow](#sequential-data-flow)
4. [REST API & Payload Reference](#rest-api--payload-reference)
5. [SSE Stream Event Payloads](#sse-stream-event-payloads)
6. [Error Payloads (RFC 7807 `ProblemDetail`)](#error-payloads-rfc-7807-problemdetail)
7. [Run Statuses & Step Phases](#run-statuses--step-phases)
8. [Built-in Tools & Safety Boundaries](#built-in-tools--safety-boundaries)
9. [Configuration & Local Ollama Settings](#configuration--local-ollama-settings)
10. [Prerequisites & Run Locally](#prerequisites--run-locally)
11. [Production Profile & Docker](#production-profile--docker)
12. [Running Tests](#running-tests)

---

## Why This Architecture Is Used

Small local models (`llama3.2:latest`) can run into real production failures inside an unguarded, hidden loop (infinite tool retries, context overflow, premature "done" answers, lost audit trails, and blocked HTTP threads). Every major component in this repository addresses one specific risk:

| Component / Pattern | Why It Is Used |
| --- | --- |
| Explicit `ChatModel.call(Prompt)` + `ToolCallingManager` (`RecursiveAgentOrchestrator`) | Avoids hiding the loop inside an opaque advisor chain. Lets every iteration persist to the DB, stream over SSE, check cancellation, enforce token/time/iteration budgets, and detect repeated loops. |
| Separate Actor + Critic (`GoalVerifier`) | Small local models often stop after doing only half the task. Calling a second JSON-mode pass (`temperature=0.0`, `think` omitted when `think-mode=off`) against real tool evidence and checklist state forces recursion until every criterion passes. |
| `LoopDetector` | Detects repeated identical `(toolName, normalizedArgs)` calls. First injects a `REFLECT` nudge telling the model to change strategy; if repeated again, aborts with `STUCK_IN_LOOP` instead of burning tokens forever. |
| `OllamaRetrySupport` | Retries transient HTTP/network errors (`ConnectException`, timeouts, `408`, `429`, `5xx`) with exponential backoff while polling the cancellation flag so cancels take effect quickly. |
| `AgentRunControlRegistry` + bounded `agentExecutor` | Decouples slow recursive runs from Tomcat HTTP threads, bounds concurrency/queue depth, propagates SLF4J MDC (`requestId`), and supports cooperative cancellation without unsafe thread killing. |
| Short repository transactions (no `@Transactional` on the loop) | Holding a JDBC connection open for 30–300 seconds during Ollama inference starves the DB pool. Persisting each `AgentStep` immediately lets REST polling and SSE replay observe live progress safely. |
| Context compaction (`compactConversation`) + tool output truncation | Keeps the system prompt, original goal, and recent turns inside `numCtx` (`8192`) without splitting an `AssistantMessage(toolCalls)` from its `ToolResponseMessage`. Prevents malformed Ollama tool histories and context blowups. |
| `ToolContext` for `runId` (`TaskChecklistTools`) | Injects the authoritative `runId` outside the LLM JSON schema so the model cannot spoof or corrupt another run's checklist. |
| `DefaultToolExecutionExceptionProcessor(false)` | Turns Java tool exceptions into text observations returned to the LLM, allowing it to diagnose bad paths/expressions and self-correct instead of crashing the whole run. |
| `AgentEventPublisher` with replay | Replays persisted `status` and `step` records on SSE connect before attaching to live broadcasts, so late-joining browsers or reconnecting clients never miss history. |
| `RequestCorrelationFilter` (MDC `X-Request-Id`) | Ties every HTTP request, `ProblemDetail` error payload, async worker log, and run iteration together with one searchable correlation ID. |
| `thinkMode = off` default | Non-thinking models like `llama3.2:latest` reject Ollama's `think` parameter with HTTP 400. Defaulting to `off` omits the `think` field completely, while thinking-capable models can still pass `false`, `low`, `medium`, `high`, or `true`. |
| Sandboxed `WorkspaceFileTools` + safe `CalculatorTools` + disabled `HttpFetchTools` | Prevents path traversal / symlink escape, removes `ScriptEngine` RCE risk, and blocks SSRF by default until explicitly enabled with a host allowlist and private-IP rejection. |

---

## Actual End-to-End Flow

```mermaid
flowchart TD
    A["Client / Web UI"] -->|"POST /api/v1/agent/runs (async) or /sync"| B["RequestCorrelationFilter (sets X-Request-Id + MDC)"]
    B --> C["AgentController (@Valid AgentRunRequest)"]
    C --> D["AgentExecutionService.createRun (applies defaults & hardMaxIterations, saves QUEUED AgentRun)"]
    D -->|"async: submit to agentExecutor, return 202"| E["RecursiveAgentOrchestrator.execute(runId)"]
    D -->|"sync: execute inline"| E
    E --> F["Register cancel flag + status=RUNNING + persist PLAN step"]
    F --> G{"Guardrail checks:\ncancelled? timed out?\ntoken budget? max iterations?"}
    G -->|"Yes"| Z["finalizeRun (status, finalAnswer/error, completedAt, SSE done)"]
    G -->|"No"| H["compactConversation + buildChatOptions(tools, ToolContext(runId), thinkMode)"]
    H --> I["OllamaRetrySupport -> ChatModel.call(prompt) (llama3.2:latest)"]
    I --> J{"assistantMessage.hasToolCalls()?"}
    J -->|"Yes"| K["LoopDetector.observe(toolCalls)"]
    K -->|"ABORT"| Z
    K -->|"NUDGE"| L["Persist REFLECT step + append nudge UserMessage"]
    L --> G
    K -->|"CONTINUE"| M["Persist ACT step -> ToolCallingManager.executeToolCalls"]
    M --> N["Truncate oversized tool output -> append to history & toolEvidence -> persist OBSERVE step(s) + SSE"]
    N --> G
    J -->|"No (draft final answer)"| O{"verifyCompletion enabled?"}
    O -->|"No"| P["Persist COMPLETE step"]
    P --> Z
    O -->|"Yes"| Q{"verificationAttempts < maxVerificationAttempts?"}
    Q -->|"No"| Z
    Q -->|"Yes"| R["status=VERIFYING -> GoalVerifier.verify (JSON mode, temp=0)"]
    R --> S["Accumulate tokens + persist VERIFY step + SSE"]
    S --> T{"satisfied && confidence >= minConfidence?"}
    T -->|"Yes"| P
    T -->|"No (missing work)"| U["Append draft + critic feedback & missingItems -> status=RUNNING -> persist REFLECT step"]
    U --> G
```

### Step-by-Step Lifecycle Explanation

1. **Ingress & Correlation**: `RequestCorrelationFilter` reads or generates `X-Request-Id`, stores it in SLF4J MDC, and echoes it on the response header.
2. **Validation**: `AgentController` validates `AgentRunRequest` using Jakarta Bean Validation. Invalid input stops immediately with HTTP `400` RFC 7807 `ProblemDetail`.
3. **Run Creation**: `AgentExecutionService.createRun` clamps `maxIterations` to `agent.defaults.hard-max-iterations`, applies server defaults (`maxTotalTokens`, `maxDurationSeconds`, `verifyCompletion`, `thinkMode`), and persists a `QUEUED` `AgentRun` row in H2 (or PostgreSQL in `prod`).
4. **Dispatch**:
   - `POST /api/v1/agent/runs` hands `orchestrator.execute(runId)` to the bounded `agentExecutor` pool (copying MDC `requestId`) and returns `202 Accepted` immediately with `statusUrl` and `streamUrl`.
   - `POST /api/v1/agent/runs/sync` executes `orchestrator.execute(runId)` on the request thread and returns the final `AgentRunResponse`.
5. **Loop Initialization**: `RecursiveAgentOrchestrator` registers a cooperative `AtomicBoolean` cancel flag in `AgentRunControlRegistry`, updates `status=RUNNING`, records the initial `PLAN` step listing available tools, and seeds the conversation with `AgentPrompts.SYSTEM_PROMPT` + goal + optional `acceptanceCriteria`.
6. **Guardrail Gate (top of every iteration)**: Checks cancellation (`CANCELLED`), wall-clock deadline (`TIMED_OUT`), cumulative token budget (`BUDGET_EXCEEDED`), and `iterationCount >= maxIterations` (`MAX_ITERATIONS_REACHED`).
7. **Context Compaction & Single Model Turn**: `compactConversation` trims old middle messages if needed without splitting any `AssistantMessage(toolCalls)` from its `ToolResponseMessage`. `OllamaRetrySupport` invokes `chatModel.call(prompt)` with exponential backoff on transient failures, then adds token usage to `AgentRun`.
8. **Branch A — Tool Call Requested (`hasToolCalls() == true`)**:
   - `LoopDetector` checks for consecutive identical calls (`NUDGE` once with a `REFLECT` prompt, or `ABORT` with `STUCK_IN_LOOP`).
   - Otherwise persists an `ACT` step, runs the matching `@Tool` bean(s) via `ToolCallingManager`, truncates oversized outputs while preserving tool IDs/names, records compact summaries into `toolEvidence`, persists `OBSERVE` step(s), emits SSE events, and loops back to Step 6.
9. **Branch B — Draft Final Answer (`hasToolCalls() == false`)**:
   - If `verifyCompletion` is `false`, persists `COMPLETE` and finalizes as `COMPLETED`.
   - If `verifyCompletion` is `true` and verification attempts remain, switches `status=VERIFYING` and calls `GoalVerifier.verify(...)` with the goal, acceptance criteria, DB checklist summary, recent `toolEvidence`, and draft answer.
   - `GoalVerifier` extracts JSON leniently (stripping `<think>` blocks and markdown fences) into `VerificationVerdict`.
   - If `satisfied == true && confidence >= minVerificationConfidence`, persists `COMPLETE` and finalizes as `COMPLETED`.
   - Otherwise appends the critic's `feedback` and `missingItems` as a `UserMessage`, sets `status=RUNNING`, persists a `REFLECT` step, and recurses back to Step 6 so the agent fixes every missing item.
10. **Finalization**: `finalizeRun` writes the terminal status, `finalAnswer`, `errorMessage`, and `completedAt`, emits final SSE `status` + `done` events, closes all `SseEmitter`s, unregisters the cancel flag, and restores MDC keys in `finally`.

---

## Sequential Data Flow

```mermaid
sequenceDiagram
    autonumber
    participant Client as Client / Web Console
    participant Filter as RequestCorrelationFilter
    participant Ctrl as AgentController
    participant Svc as AgentExecutionService
    participant Pool as agentExecutor
    participant Orch as RecursiveAgentOrchestrator
    participant DB as JPA / H2 (or PostgreSQL)
    participant SSE as AgentEventPublisher
    participant Ollama as Ollama (llama3.2:latest)
    participant Tools as ToolCallingManager + @Tool Beans
    participant Verifier as GoalVerifier

    Client->>Filter: POST /api/v1/agent/runs {goal, acceptanceCriteria, ...}
    Filter->>Ctrl: Forward with MDC requestId
    Ctrl->>Svc: startAsync(AgentRunRequest)
    Svc->>DB: save AgentRun(status=QUEUED)
    Svc->>Pool: submit execute(runId) [MDC copied]
    Svc-->>Client: 202 Accepted (AgentRunSummary + statusUrl + streamUrl)

    Client->>Ctrl: GET /api/v1/agent/runs/{runId}/stream
    Ctrl->>Svc: streamRun(runId)
    Svc->>DB: load AgentRun + existing AgentStep rows
    Svc->>SSE: register emitter & replay status + past steps

    Pool->>Orch: execute(runId)
    Orch->>DB: update status=RUNNING, save PLAN step
    Orch->>SSE: publish status(RUNNING) + step(PLAN)

    loop Until verified complete or guardrail hit
        Orch->>Orch: Check cancel / timeout / token budget / maxIterations
        Orch->>Orch: compactConversation() + buildChatOptions(ToolContext runId)
        Orch->>Ollama: ChatModel.call(Prompt) [with OllamaRetrySupport]
        Ollama-->>Orch: ChatResponse (AssistantMessage + Usage + optional Reasoning)
        Orch->>DB: addTokenUsage()
        alt Assistant requested tool call(s)
            Orch->>Orch: LoopDetector.observe(toolCalls)
            Orch->>DB: save ACT step
            Orch->>SSE: publish step(ACT)
            Orch->>Tools: executeToolCalls(prompt, response)
            Tools->>DB: (if TaskChecklistTools) upsert/query AgentTaskItem by runId
            Tools-->>Orch: ToolExecutionResult (ToolResponseMessage)
            Orch->>Orch: truncateToolResponses() + record toolEvidence
            Orch->>DB: save OBSERVE step(s)
            Orch->>SSE: publish step(OBSERVE)
        else Draft final answer (no tool calls)
            Orch->>DB: update status=VERIFYING, verificationAttempts++
            Orch->>SSE: publish status(VERIFYING)
            Orch->>DB: load AgentTaskItem checklist summary
            Orch->>Verifier: verify(goal, criteria, checklist, toolEvidence, draft)
            Verifier->>Ollama: ChatModel.call(JSON prompt, temp=0)
            Ollama-->>Verifier: Raw JSON text + Usage
            Verifier-->>Orch: VerificationVerdict(satisfied, confidence, feedback, missingItems)
            Orch->>DB: addTokenUsage() + save VERIFY step
            Orch->>SSE: publish step(VERIFY)
            alt Not satisfied
                Orch->>Orch: Append draft + critic feedback to conversation
                Orch->>DB: update status=RUNNING, save REFLECT step
                Orch->>SSE: publish status(RUNNING) + step(REFLECT)
            else Satisfied & confidence >= threshold
                Orch->>DB: save COMPLETE step + finalize AgentRun(COMPLETED)
                Orch->>SSE: publish step(COMPLETE) + status(COMPLETED) + done
            end
        end
    end
```

### Data Transformation Across Layers

| Stage | Input Object | Output / Persisted Object | Why |
| --- | --- | --- | --- |
| HTTP Ingress | Raw JSON body | `AgentRunRequest` | Validates bounds/patterns before creating DB rows or calling Ollama. |
| Run Creation | `AgentRunRequest` + `AgentProperties` | `AgentRun` (`QUEUED`) + `AgentRunSummary` | Applies server defaults/hard caps and gives async callers `statusUrl`/`streamUrl`. |
| Actor Turn | Compacted `List<Message>` + `OllamaChatOptions` | `ChatResponse` (`AssistantMessage`, `Usage`, `ReasoningPart`) | Keeps model options deterministic and tracks token spend per turn. |
| Tool Call | `Prompt` + `ChatResponse` + `ToolContext(runId)` | `ToolResponseMessage` (truncated) + `AgentStep` (`ACT`/`OBSERVE`) | Isolates run data, protects context window size, and audits every call/result. |
| Critic Gate | Goal + criteria + checklist + `toolEvidence` + draft | `VerificationVerdict` + `AgentStep` (`VERIFY`) | Grounds completion checks in real observations rather than trusting self-claims. |
| Live Stream | `AgentStep` | `AgentStepResponse` JSON over SSE | Guarantees live events and replayed events share the exact same schema without exposing JPA entities. |
| Detail Read | `AgentRun` + `List<AgentStep>` + `List<AgentTaskItem>` | `AgentRunResponse` | Returns one complete, immutable audit snapshot to clients. |

---

## REST API & Payload Reference

Base URL (default): `http://localhost:8080`

| Method | Endpoint | Purpose | Success Code |
| --- | --- | --- | --- |
| `POST` | `/api/v1/agent/runs` | Start an async recursive run (non-blocking) | `202 Accepted` |
| `POST` | `/api/v1/agent/runs/sync` | Run synchronously until terminal state | `200 OK` |
| `GET` | `/api/v1/agent/runs?limit=20` | List newest runs (`limit` clamped `1..100`) | `200 OK` |
| `GET` | `/api/v1/agent/runs/{runId}` | Get full run details, checklist, and steps | `200 OK` |
| `GET` | `/api/v1/agent/runs/{runId}/stream` | Stream live + replayed SSE events | `200 OK` (`text/event-stream`) |
| `POST` | `/api/v1/agent/runs/{runId}/cancel` | Cooperatively cancel a queued/active run | `200 OK` |
| `GET` | `/api/v1/health` | Service status, Ollama probe, active runs, tools | `200 OK` |

---

### Request Payload: `AgentRunRequest`

Used by both `POST /api/v1/agent/runs` and `POST /api/v1/agent/runs/sync`:

```json
{
  "goal": "Calculate the compound amount of 1250 at 8.5% annual interest for 6 years, save a markdown report to finance/compound.md, and read it back to confirm.",
  "acceptanceCriteria": "File finance/compound.md exists and contains the exact calculated amount and formula.",
  "maxIterations": 12,
  "maxTotalTokens": 60000,
  "maxDurationSeconds": 300,
  "verifyCompletion": true,
  "thinkMode": "off"
}
```

| Field | Type | Required | Constraints | Default | Why It Exists |
| --- | --- | --- | --- | --- | --- |
| `goal` | `string` | Yes | `@NotBlank`, max `8000` chars | — | Primary objective passed to actor and verifier. |
| `acceptanceCriteria` | `string` | No | max `4000` chars | `null` | Explicit done-definition evaluated by `GoalVerifier`. |
| `maxIterations` | `integer` | No | `1..100` (capped server-side by `hard-max-iterations=25`) | `12` | Prevents unbounded loops. |
| `maxTotalTokens` | `integer` | No | `>= 1000` | `60000` | Prevents runaway compute/token spend. |
| `maxDurationSeconds` | `integer` | No | `10..3600` | `300` | Enforces hard wall-clock execution limit. |
| `verifyCompletion` | `boolean` | No | `true` / `false` | `true` | Toggles the `GoalVerifier` critic gate. |
| `thinkMode` | `string` | No | `off`, `none`, `true`, `false`, `on`, `low`, `medium`, `high` | `"off"` | `off`/`none` omits Ollama's `think` field (safe for `llama3.2:latest`); use `false`/`low`/`medium`/`high`/`true` only on thinking-capable models. |

---

### 1. `POST /api/v1/agent/runs` (Async)

Starts a background run on `agentExecutor` and returns `202 Accepted` with a `Location` header pointing to `statusUrl`.

**Response (`202 Accepted` — `AgentRunSummary`)**:
```json
{
  "id": "aeaf119a-0c67-4ac6-9c67-1a459f4715a4",
  "goal": "List workspace files and create a brief summary note in summary.md",
  "status": "QUEUED",
  "iterationCount": 0,
  "maxIterations": 12,
  "verificationAttempts": 0,
  "totalTokens": 0,
  "modelName": null,
  "createdAt": "2026-12-29T17:58:00.123Z",
  "completedAt": null,
  "statusUrl": "/api/v1/agent/runs/aeaf119a-0c67-4ac6-9c67-1a459f4715a4",
  "streamUrl": "/api/v1/agent/runs/aeaf119a-0c67-4ac6-9c67-1a459f4715a4/stream"
}
```

```bash
curl -X POST http://localhost:8080/api/v1/agent/runs \
  -H "Content-Type: application/json" \
  -d '{"goal": "List workspace files and create a brief summary note in summary.md"}'
```

---

### 2. `POST /api/v1/agent/runs/sync` (Blocking)

Executes the recursive loop synchronously and returns `200 OK` with the full `AgentRunResponse` (same schema as `GET /api/v1/agent/runs/{runId}` below).

```bash
curl -X POST http://localhost:8080/api/v1/agent/runs/sync \
  -H "Content-Type: application/json" \
  -d '{
    "goal": "Calculate the compound amount of 1250 at 8.5% annual interest for 6 years, save a markdown report to finance/compound.md, and read it back to confirm.",
    "acceptanceCriteria": "File finance/compound.md exists and contains the exact calculated amount and formula.",
    "maxIterations": 12,
    "verifyCompletion": true,
    "thinkMode": "off"
  }'
```

---

### 3. `GET /api/v1/agent/runs?limit=20`

Returns a JSON array of `AgentRunSummary` objects ordered newest-first (`limit` defaults to `20`, clamped to `1..100`).

```bash
curl "http://localhost:8080/api/v1/agent/runs?limit=10"
```

---

### 4. `GET /api/v1/agent/runs/{runId}`

Returns the complete run snapshot (`AgentRunResponse`), including token metrics, checklist items, and ordered execution steps.

**Response (`200 OK` — `AgentRunResponse`)**:
```json
{
  "id": "aeaf119a-0c67-4ac6-9c67-1a459f4715a4",
  "goal": "Calculate 25 * 4 and save it to result.txt",
  "acceptanceCriteria": "File result.txt contains 100",
  "status": "COMPLETED",
  "finalAnswer": "Calculated 25 * 4 = 100 and saved it to result.txt.",
  "errorMessage": null,
  "iterationCount": 4,
  "maxIterations": 12,
  "verificationAttempts": 2,
  "verifyCompletion": true,
  "thinkMode": "off",
  "promptTokens": 630,
  "completionTokens": 160,
  "totalTokens": 790,
  "modelName": "llama3.2:latest",
  "createdAt": "2026-12-29T17:58:00.123Z",
  "updatedAt": "2026-12-29T17:58:08.450Z",
  "completedAt": "2026-12-29T17:58:08.450Z",
  "checklist": [
    {
      "key": "calc",
      "description": "Compute 25 * 4",
      "status": "DONE",
      "notes": "Result is 100",
      "updatedAt": "2026-12-29T17:58:02.100Z"
    }
  ],
  "steps": [
    {
      "id": 1,
      "iteration": 0,
      "phase": "PLAN",
      "reasoning": null,
      "toolName": null,
      "toolArguments": null,
      "toolOutput": null,
      "content": "Initialized recursive agent loop with tools: calculate, getChecklist, getCurrentDateTime, listWorkspaceFiles, readWorkspaceFile, searchWorkspaceFiles, upsertChecklistItem, writeWorkspaceFile",
      "promptTokens": 0,
      "completionTokens": 0,
      "durationMs": 0,
      "createdAt": "2026-12-29T17:58:00.200Z"
    },
    {
      "id": 2,
      "iteration": 1,
      "phase": "ACT",
      "reasoning": null,
      "toolName": "calculate",
      "toolArguments": "calculate({\"expression\":\"25 * 4\"})",
      "toolOutput": null,
      "content": "",
      "promptTokens": 100,
      "completionTokens": 25,
      "durationMs": 920,
      "createdAt": "2026-12-29T17:58:01.120Z"
    },
    {
      "id": 3,
      "iteration": 1,
      "phase": "OBSERVE",
      "reasoning": null,
      "toolName": "calculate",
      "toolArguments": null,
      "toolOutput": "100",
      "content": null,
      "promptTokens": 0,
      "completionTokens": 0,
      "durationMs": 4,
      "createdAt": "2026-12-29T17:58:01.125Z"
    },
    {
      "id": 4,
      "iteration": 2,
      "phase": "VERIFY",
      "reasoning": null,
      "toolName": null,
      "toolArguments": null,
      "toolOutput": null,
      "content": "satisfied=false confidence=0.40 feedback=File missing missing=[Write result to result.txt]",
      "promptTokens": 80,
      "completionTokens": 25,
      "durationMs": 640,
      "createdAt": "2026-12-29T17:58:04.010Z"
    }
  ]
}
```

```bash
curl http://localhost:8080/api/v1/agent/runs/<runId>
```

---

### 5. `GET /api/v1/agent/runs/{runId}/stream` (SSE)

Streams live updates using `text/event-stream`. On connect, it immediately replays the current `status` and all persisted `step` events; if the run is already terminal, it emits `done` and closes cleanly.

```bash
curl -N http://localhost:8080/api/v1/agent/runs/<runId>/stream
```

---

### 6. `POST /api/v1/agent/runs/{runId}/cancel`

Requests cooperative cancellation. No request body is required. Returns `200 OK` with `AgentRunSummary`:
- If **queued** (worker hasn't started): marks `status = CANCELLED` immediately and emits `done`.
- If **running**: sets the `AtomicBoolean` flag; the orchestrator stops at the next guardrail or retry-sleep checkpoint.
- If **already terminal**: returns the current summary unchanged.

```bash
curl -X POST http://localhost:8080/api/v1/agent/runs/<runId>/cancel
```

---

### 7. `GET /api/v1/health`

Probes Ollama's `GET /api/tags` endpoint (2-second timeout) and returns `UP` when reachable or `DEGRADED` when unreachable.

**Response (`200 OK` — `HealthResponse`)**:
```json
{
  "status": "UP",
  "ollamaReachable": true,
  "ollamaBaseUrl": "http://localhost:11434",
  "model": "llama3.2:latest",
  "activeRuns": 0,
  "registeredTools": [
    "calculate",
    "getChecklist",
    "getCurrentDateTime",
    "listWorkspaceFiles",
    "readWorkspaceFile",
    "searchWorkspaceFiles",
    "upsertChecklistItem",
    "writeWorkspaceFile"
  ],
  "timestamp": "2026-12-29T17:58:10.000Z"
}
```

```bash
curl http://localhost:8080/api/v1/health
```

---

## SSE Stream Event Payloads

Every event sent on `GET /api/v1/agent/runs/{runId}/stream` uses one of three named event types:

1. **`event: status`**
   ```json
   {
     "runId": "aeaf119a-0c67-4ac6-9c67-1a459f4715a4",
     "status": "VERIFYING",
     "iteration": 2,
     "message": "Verifying completion (attempt 1)"
   }
   ```
2. **`event: step`** — identical JSON schema to an element of `AgentRunResponse.steps` (`AgentStepResponse`).
3. **`event: done`** — terminal event emitted right before the server closes the SSE connection:
   ```json
   {
     "runId": "aeaf119a-0c67-4ac6-9c67-1a459f4715a4",
     "status": "COMPLETED",
     "finalAnswer": "Calculated 25 * 4 = 100 and saved it to result.txt.",
     "errorMessage": ""
   }
   ```

---

## Error Payloads (RFC 7807 `ProblemDetail`)

All errors return a consistent JSON structure with `timestamp` and `requestId` (matching `X-Request-Id`):

**Validation error (`400 Bad Request`)**:
```json
{
  "type": "urn:recursive-agent:error:validation",
  "title": "Invalid Request",
  "status": 400,
  "detail": "Request validation failed",
  "errors": {
    "goal": "goal must not be blank"
  },
  "timestamp": "2026-12-29T17:58:12.100Z",
  "requestId": "06abdc80-9e9e-424e-a275-102b08305fb5"
}
```

**Missing run (`404 Not Found`)**:
```json
{
  "type": "urn:recursive-agent:error:not-found",
  "title": "Resource Not Found",
  "status": 404,
  "detail": "Agent run not found: does-not-exist",
  "timestamp": "2026-12-29T17:58:12.200Z",
  "requestId": "8f29c3a4-4f88-4012-90c2-8c88c4b18e01"
}
```

**Unhandled server error (`500 Internal Server Error`)**:
```json
{
  "type": "urn:recursive-agent:error:internal",
  "title": "Internal Server Error",
  "status": 500,
  "detail": "An unexpected internal error occurred",
  "timestamp": "2026-12-29T17:58:12.300Z",
  "requestId": "9a1c17e0-1b2e-4f08-9e09-2f43d8cc31aa"
}
```

---

## Run Statuses & Step Phases

### `AgentRunStatus`

| Status | Terminal? | Meaning |
| --- | --- | --- |
| `QUEUED` | No | Saved to DB, waiting for a worker thread in `agentExecutor`. |
| `RUNNING` | No | Actively calling Ollama and executing tools. |
| `VERIFYING` | No | Draft answer received; `GoalVerifier` is evaluating completion. |
| `COMPLETED` | Yes | Goal finished (and verified when `verifyCompletion=true`). |
| `FAILED` | Yes | Unrecoverable exception (e.g., exhausted retries or empty LLM response). |
| `MAX_ITERATIONS_REACHED` | Yes | Hit `maxIterations` or `maxVerificationAttempts` (latest draft preserved in `finalAnswer`). |
| `TIMED_OUT` | Yes | Exceeded `maxDurationSeconds` wall-clock deadline. |
| `BUDGET_EXCEEDED` | Yes | Reached `maxTotalTokens` across actor + verifier calls. |
| `STUCK_IN_LOOP` | Yes | Repeated identical tool calls even after a `REFLECT` nudge. |
| `CANCELLED` | Yes | Cancelled via `POST /api/v1/agent/runs/{runId}/cancel`. |

### `AgentStepPhase`

| Phase | Recorded When |
| --- | --- |
| `PLAN` | Loop starts (lists all registered tool names). |
| `ACT` | Model requests one or more tool calls (captures arguments and optional reasoning). |
| `OBSERVE` | Tool execution returns (captures truncated tool output and latency). |
| `VERIFY` | `GoalVerifier` returns `satisfied`, `confidence`, `feedback`, and `missingItems`. |
| `REFLECT` | `LoopDetector` nudges the model OR `GoalVerifier` rejects a draft and feeds feedback back in. |
| `COMPLETE` | Final answer accepted. |
| `ERROR` | Loop abort, max verification attempts hit, or fatal exception. |

---

## Built-in Tools & Safety Boundaries

| Tool Name | Class | Purpose | Safety Boundary |
| --- | --- | --- | --- |
| `listWorkspaceFiles` | `WorkspaceFileTools` | Lists entries in a workspace subfolder (max 200). | Path normalization rejects absolute paths & `../` traversal. |
| `readWorkspaceFile` | `WorkspaceFileTools` | Reads a UTF-8 file inside the workspace. | Symlink escape check (`toRealPath`) + `maxFileBytes` cap. |
| `writeWorkspaceFile` | `WorkspaceFileTools` | Creates/overwrites a UTF-8 file in the workspace. | Symlink escape check + `maxFileBytes` cap. |
| `searchWorkspaceFiles` | `WorkspaceFileTools` | Case-insensitive substring search (depth 8). | Skips symlinks & oversized/binary files + `maxSearchResults` cap. |
| `calculate` | `CalculatorTools` | Evaluates math (`+ - * / % ^`, `sqrt`, `abs`, `round`, `floor`, `ceil`, `min`, `max`, `pow`, `log`, `pi`, `e`). | Custom recursive-descent parser (no `ScriptEngine`/eval), max 500 chars. |
| `upsertChecklistItem` | `TaskChecklistTools` | Creates/updates a per-run sub-task (`PENDING`/`IN_PROGRESS`/`DONE`/`BLOCKED`). | `runId` injected via hidden `ToolContext` (cannot be spoofed). |
| `getChecklist` | `TaskChecklistTools` | Reads all sub-tasks for the current run. | Scoped strictly to `ToolContext` `runId`. |
| `getCurrentDateTime` | `DateTimeTools` | Returns ISO-8601 date/time + weekday for an IANA zone. | Defaults to `UTC`; validates zone ID cleanly. |
| `httpGet` | `HttpFetchTools` | Optional outbound HTTP GET (**disabled by default**). | Host allowlist, `http/https` only, blocks redirects, blocks private/loopback IPs, timeout + byte cap. |

---

## Configuration & Local Ollama Settings

Configured in [src/main/resources/application.properties](src/main/resources/application.properties):

```properties
spring.ai.model.chat=ollama
spring.ai.ollama.base-url=http://localhost:11434
spring.ai.ollama.chat.options.model=llama3.2:latest
```

> **Spring AI 2.x note:** `spring.ai.ollama.chat.options.model` continues to work via delegation in Spring AI 2.1.1; the flattened 2.x property alias is `spring.ai.ollama.chat.model`.

> **Model note (`llama3.2:latest`):** `llama3.2:latest` supports native Ollama tool calling and does not support the `think` parameter, which is handled automatically by `agent.defaults.think-mode=off`.

Key `agent.*` properties (validated at startup by `AgentProperties`):
- `agent.defaults.max-iterations=12` / `agent.defaults.hard-max-iterations=25`
- `agent.defaults.max-verification-attempts=4` / `agent.defaults.min-verification-confidence=0.75`
- `agent.defaults.max-duration-seconds=300` / `agent.defaults.max-total-tokens=60000`
- `agent.defaults.max-consecutive-identical-calls=2`
- `agent.defaults.think-mode=off` / `agent.defaults.temperature=0.2` / `agent.defaults.num-ctx=8192`
- `agent.defaults.max-tool-output-chars=8000` / `agent.defaults.max-context-messages=24`
- `agent.workspace.root=./workspace`
- `agent.tools.http.enabled=false`

---

## Prerequisites & Run Locally

1. Java 21
2. Maven 3.9+ (or open directly in IntelliJ IDEA, which bundles Maven)
3. Local Ollama running with `llama3.2:latest`:
   ```bash
   ollama serve
   ollama pull llama3.2:latest
   ```
4. Start the service:
   ```bash
   mvn spring-boot:run
   ```
5. Open **http://localhost:8080** in your browser to submit tasks and watch every step stream live.

---

## Production Profile & Docker

For PostgreSQL deployments, add the `org.postgresql:postgresql` runtime dependency to `pom.xml`, manage schema migrations (e.g. Flyway/Liquibase), and start with:

```bash
DB_URL=jdbc:postgresql://db:5432/agentdb \
DB_USERNAME=agent \
DB_PASSWORD=secret \
java -jar target/recursive-agentic-ai-1.0.0.jar --spring.profiles.active=prod
```

Or run locally with Docker Compose (pointing to host Ollama):

```bash
docker compose up --build
```

---

## Running Tests

```bash
mvn test
```

All unit and Spring Boot integration tests run against a mocked `ChatModel` and in-memory H2, so no live Ollama instance is required.
