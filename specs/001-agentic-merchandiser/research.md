# Research: Agentic Merchandiser

## Agent Orchestration via Shared Session

**Decision**: DiagnosisAgent and ProposalAgent share a session ID equal to `commandContext().workflowId()`. ProposalAgent reads the diagnosis from session memory rather than receiving it as an explicit parameter.

**Rationale**: Akka session memory persists all prior agent exchanges within a session ID. By sharing the workflow ID as session ID, the ProposalAgent can reference the DiagnosisAgent's full output without the workflow passing it explicitly. This makes the "agents building on each other's context" story visible in the demo.

**Alternatives considered**: Passing the full Diagnosis record as a parameter to ProposalAgent — simpler but defeats the session memory demo narrative and creates tight coupling between workflow state and agent invocation.

---

## Agent Tools for Platform Integration

**Decision**: DiagnosisAgent exposes `@FunctionTool` methods that call platform stub clients: `getSearchSettings(category)`, `getActivePromotions(category)`, `getRecommendationRules(category)`. ProposalAgent exposes `getHistoricalPerformance(category)`.

**Rationale**: `@FunctionTool` methods on the agent class are the idiomatic Akka pattern for LLM-callable tools. The LLM decides when and which tools to invoke based on its reasoning — this is what makes the demo compelling. Stub clients return realistic fixture data that mirrors the platform's API contract.

**Alternatives considered**: Pre-fetching all data and passing it as context in the user message — simpler but loses the tool-use demonstration entirely.

---

## Structured Agent Responses

**Decision**: Both agents use `responseConformsTo(Class)` to return typed Java records (`Diagnosis`, `Proposal`).

**Rationale**: `responseConformsTo()` generates a JSON schema from the record class and instructs the model to conform to it without manual JSON instructions in the system prompt. It is the preferred Akka pattern for structured LLM output.

**Alternatives considered**: `responseAs(Class)` with manual JSON instructions — less reliable, requires prompt engineering to maintain schema compliance.

---

## Guardrails as Deployment-Time Policy

**Decision**: A `PromotionSafetyGuard` (`TextGuardrail`) is configured in `application.conf` under `akka.javasdk.agent.guardrails`, applied to all agents via `agents = ["*"]`. No workflow step or guardrail agent is created.

**Rationale**: Guardrails are cross-cutting policy, not flow logic. The Akka runtime intercepts model responses and throws `GuardrailException` on violation. The workflow step recovery handles the exception and transitions to FAILED. This keeps agent code entirely clean of safety concerns.

**Alternatives considered**: A separate GuardrailAgent or validation step — explicitly prohibited by project constitution (Principle II).

---

## Workflow HITL with thenPause()

**Decision**: After the proposal step completes, the workflow calls `thenPause()`. The merchandiser submits decisions via a `submitDecision(List<ReviewDecision>)` command, which resumes the workflow and transitions to the publish step.

**Rationale**: `thenPause()` is the idiomatic Akka pattern for human-in-the-loop. Workflow state persists durably while paused, surviving restarts. The review HTTP API simply forwards the merchandiser's decision to the workflow command handler.

---

## Signal Ingestion: Dual Path

**Decision**: Both a `POST /api/signals` endpoint and a `SignalTopicConsumer` (`@Consume.FromTopic("analytics-signals")`) accept signals. Both derive a workflow ID from the signal (e.g., `category + "-" + epoch-millis`) and call `componentClient.forWorkflow(id).method(MerchandiserWorkflow::start).invoke(signal)`.

**Rationale**: The workflow ID derivation ensures signals for the same category within a short window don't create duplicate workflows. Using the same `start()` command from both paths guarantees identical pipeline behavior regardless of ingestion path.

---

## Recommendation Querying via View

**Decision**: `MerchandiserView` uses `@Consume.FromWorkflow(MerchandiserWorkflow.class)` to project workflow state into a queryable table. No separate entity is introduced.

**Rationale**: The Workflow is the source of truth (Constitution Principle IV). The View provides query access via `SELECT`. A sibling entity would be redundant — the workflow state already contains everything needed.

---

## Recommendation Expiry via Timer

**Decision**: When the workflow transitions to `AWAITING_REVIEW`, it schedules a single timer via `TimerScheduler` to invoke `MerchandiserWorkflow::expire` after a configurable timeout. The `expire()` command transitions to `EXPIRED` only if the current status is still `AWAITING_REVIEW`.

**Rationale**: Timers are the idiomatic Akka pattern for workflow expiry. The idempotency check (`if status != AWAITING_REVIEW, ignore`) ensures that a timer firing after a decision has already been submitted has no effect.

---

## UI: Static HTML from Endpoint

**Decision**: A two-tab HTML/JS page is served as a static classpath resource from the Akka HTTP endpoint (`GET /`). No separate frontend project.

**Rationale**: For a demo, a single deployable artifact is sufficient. The UI uses `fetch()` to call the same HTTP API endpoints. No build tooling or separate server is needed.