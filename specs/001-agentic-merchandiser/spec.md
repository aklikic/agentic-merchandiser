# Feature Specification: Agentic Merchandiser

**Feature Branch**: `001-agentic-merchandiser`
**Created**: 2026-03-17
**Status**: Draft

## Overview

An internal agent for merchandisers that reacts to analytics signals, reasons over live shopper behavior, and proposes corrective actions across search, recommendations, and promotions. Proposed changes are held in a durable human approval queue before being published to the downstream platform services.

The agent pipeline consists of two specialized agents orchestrated by a durable workflow: a **Diagnosis Agent** that identifies root causes using tool calls against platform data, and a **Proposal Agent** that turns the diagnosis into concrete corrective changes with projected impact. Both agents share session context so the proposal builds naturally on the diagnosis. Guardrails are applied via configuration on each agent — screening model responses for unsafe or unprofitable content without requiring a separate pipeline step.

The demo includes a simple two-tab web UI: one tab for submitting analytics signals (simulating the platform triggering the agent pipeline), and one tab for the merchandiser review queue.

---

## System Boundaries

```
┌─────────────────────────────────┐
│  UPSTREAM: Analytics Pipeline   │
│  - Aggregates raw clickstream   │
│  - Detects threshold crossings  │
│  - Emits pre-aggregated signals │
└──────────────┬──────────────────┘
               │ Analytics Signal
               │ (POST API or message topic)
               ▼
┌─────────────────────────────────┐
│  THIS SYSTEM: Agentic           │
│  Merchandiser                   │
│                                 │
│  Diagnosis Agent                │
│    └─ tool calls ──────────────►│──► Platform Read APIs
│  Proposal Agent (+ guardrails)  │    (search settings,
│  Workflow (durable HITL state)  │     promotions,
│  Review HTTP API                │     recommendation rules)
│  Merchandiser UI                │
└──────────────┬──────────────────┘
               │ Approved changes only
               ▼
┌─────────────────────────────────┐
│  DOWNSTREAM: Commerce Services  │
│  - Search ranking service       │
│  - Recommendations service      │
│  - Promotions service           │
└─────────────────────────────────┘
```

**Upstream — Analytics Pipeline (out of scope)**
The upstream analytics infrastructure aggregates raw shopper events (clicks, searches, abandonments) into rolling-window metrics and detects when a category metric crosses a business-defined threshold. It is responsible for the decision to fire a signal. This system receives only pre-aggregated, threshold-crossing signals — never raw clickstream events. Expected volume: single digits to low tens of signals per day across all categories.

**This system — Agentic Merchandiser**
Receives signals, runs the agent pipeline (Diagnosis → Proposal), holds recommendations in durable state pending human review, and publishes only approved changes downstream. The agent pipeline is intentionally low-throughput: each execution is a meaningful, expensive LLM reasoning event triggered by a pre-qualified signal.

**Downstream — Commerce Services (out of scope)**
The downstream search, recommendations, and promotions services accept configuration updates. This system calls them only to publish approved changes. They are also called as read-only tools by the agents during reasoning (to fetch current settings). The downstream services do not know or care whether a change originated from a human operator or this agent — the API contract is the same.

---

## Clarifications

### Session 2026-03-17

- Q: What happens when two signals arrive for the same category before the first recommendation is reviewed? → A: Queue the incoming signal (replacing any previously queued signal); process the queued signal automatically once the active recommendation reaches a terminal state (COMPLETED, EXPIRED, or FAILED).
- Q: What is the consistency boundary for signal queuing, and how is the workflow identified? → A: `category + metricName` is the consistency boundary and the stable workflow ID. The workflow is long-lived — it cycles through pipeline states and auto-restarts when a queued signal is present at the end of a cycle.
- Q: What message broker is used for local run and deployment? → A: Topic consumer is disabled for local run and deployment; only the POST endpoint is active. The topic consumer is exercised via Akka TestKit in tests only.
- Q: How does the review tab update when new recommendations arrive? → A: Server-Sent Events (SSE) — the server pushes recommendation updates to the UI in real time.
- Q: What failure visibility does the merchandiser have in the UI when the agent pipeline fails? → A: Show FAILED status with the specific error type (e.g., "Guardrail violation" vs "Tool call error") in the review tab.
- Q: What happens when all proposed changes are blocked by guardrails? → A: POST /api/signals returns a recommendationId; the recommendation immediately appears as FAILED (GUARDRAIL_VIOLATION) in the review tab via SSE.

---

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Agent Pipeline Diagnoses a Problem and Proposes a Fix (Priority: P1)

An analytics signal arrives — submitted via the UI signal tab or consumed from a message topic — indicating a negative trend in a category (e.g., high search abandonment for "outdoor grills"). The workflow starts the pipeline: the Diagnosis Agent uses tools to look up current search settings, active promotions, and recommendation rules for that category, then identifies root causes. The Proposal Agent reads the diagnosis from shared session context and produces a concrete recommendation with proposed changes and projected impact. The completed recommendation appears in the review tab.

**Why this priority**: This is the core loop and the primary demo of Akka's agent orchestration. It shows two specialized agents collaborating through shared session memory, each with a clear single responsibility, orchestrated by a durable workflow.

**Independent Test**: Submit a signal via the UI signal tab with category "outdoor-grills" and abandonment rate 0.72. Verify the Diagnosis Agent calls its lookup tools, the Proposal Agent produces at least one proposed change, and the recommendation appears in the review tab.

**Acceptance Scenarios**:

1. **Given** a signal arrives with abandonment rate above threshold, **When** the Diagnosis Agent evaluates it, **Then** it calls its category data tools and produces a structured diagnosis identifying at least one root cause
2. **Given** a diagnosis is complete, **When** the Proposal Agent runs, **Then** it reads the diagnosis from shared session context and produces a recommendation with at least one proposed change and a plain-language projected impact
3. **Given** the recommendation is complete, **When** it is persisted, **Then** it appears immediately in the merchandiser review queue in the UI
4. **Given** the Diagnosis Agent cannot identify a root cause, **When** it completes, **Then** the Proposal Agent surfaces the raw signal to the review queue with a note that no actionable fix was found

---

### User Story 2 - Merchandiser Reviews and Approves or Rejects (Priority: P1)

The merchandiser opens the review tab, sees pending recommendations, and approves or rejects each proposed change. Approved changes are published to the corresponding platform service. The full decision is recorded.

**Why this priority**: Human-in-the-loop with durable pause state is the clearest demonstration of what Akka provides that no chatbot framework does. The workflow holds the full pipeline output indefinitely while waiting for the human decision, surviving restarts.

**Independent Test**: Pre-load one pending recommendation with two proposed changes. Approve the first, reject the second. Verify only the first is published and the decision record contains both outcomes.

**Acceptance Scenarios**:

1. **Given** a pending recommendation exists, **When** the merchandiser opens the review tab, **Then** they see the diagnosis summary, each proposed change, and its projected impact
2. **Given** a merchandiser approves a proposed change, **When** approval is submitted, **Then** the change is published to the relevant platform service and marked as applied in the decision record
3. **Given** a merchandiser rejects a proposed change, **When** rejection is submitted, **Then** the change is not published and the decision record captures the rejection
4. **Given** a recommendation remains unreviewed past a configurable timeout, **When** the timeout elapses, **Then** it is expired automatically with no changes published

---

### User Story 3 - Guardrails Screen Agent Responses (Priority: P2)

Guardrails are configured on the Proposal Agent to screen model responses for unsafe or unprofitable content — such as excessive discount suggestions or promotions applied to excluded categories — before the recommendation is persisted. No separate pipeline step or validation agent is needed; the guardrails operate transparently as part of the agent's response processing.

**Why this priority**: This addresses the team's question about preventing unsafe actions without adding pipeline complexity. The demo talking point is: guardrails are an operational configuration on the agent, not an extra step, so they apply consistently to every response.

**Independent Test**: Configure a guardrail that blocks discount suggestions above 30%. Submit a signal that would normally produce a 40% discount proposal. Verify the response either omits the unsafe change or replaces it with a safe alternative, and that no 40% discount appears in the review tab.

**Acceptance Scenarios**:

1. **Given** the Proposal Agent produces a response containing an unsafe promotion suggestion, **When** the configured guardrail evaluates the response, **Then** the unsafe content is blocked or replaced before the recommendation is persisted
2. **Given** a guardrail blocks content, **When** the recommendation is created, **Then** it notes that one or more suggestions were screened, without exposing raw guardrail logic to the merchandiser
3. **Given** all proposed changes are screened out by guardrails, **When** no changes remain, **Then** a recommendation IS created with status FAILED and failure reason GUARDRAIL_VIOLATION, and it appears in the review tab via SSE

---

### Edge Cases

- When a signal arrives for a `category + metricName` whose workflow is already active, the new signal is queued, replacing any previously queued signal. The queued signal is processed automatically when the current cycle terminates. At most one signal is ever queued — the latest always wins.
- If the Diagnosis Agent tool call fails mid-pipeline, the workflow transitions to FAILED with failure reason `TOOL_CALL_ERROR`; the merchandiser sees this in the review tab.
- What happens if the message broker is unavailable and signals arrive only via the POST API?
- What if the Proposal Agent produces no changes after a valid diagnosis?

---

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST accept analytics signals via a POST HTTP endpoint (active in all environments) and a message topic consumer (active in tests only via Akka TestKit; disabled for local run and deployment). Both paths MUST trigger the same agent pipeline logic.
- **FR-002**: A durable workflow MUST orchestrate the Diagnosis Agent and Proposal Agent in sequence, passing shared session context between them
- **FR-003**: The Diagnosis Agent MUST use callable tools to retrieve current category data from the platform (search settings, active promotions, recommendation rules) during reasoning
- **FR-004**: The Proposal Agent MUST read the diagnosis from shared session context and produce proposed changes with plain-language projected impact for each
- **FR-005**: Guardrails MUST be configured on the Proposal Agent to screen model responses for unsafe promotion content before recommendations are persisted; no separate validation step is required
- **FR-006**: Recommendations MUST be persisted durably by the workflow and survive service restarts in their exact pending state
- **FR-007**: The system MUST expose a review HTTP API that lists pending recommendations and accepts approve or reject decisions per proposed change
- **FR-008**: Approved changes MUST be published to the corresponding platform service; rejected changes MUST NOT be published under any circumstance
- **FR-009**: If a recommendation is not reviewed within a configurable period, it MUST be expired automatically with no changes published
- **FR-010**: The system MUST record the full decision history for every recommendation (diagnosis summary, proposed changes, guardrail outcomes, approvals, rejections, publish confirmations)
- **FR-011**: The demo UI MUST provide a signal submission tab and a recommendation review tab, both backed by the HTTP API
- **FR-013**: The review tab MUST receive recommendation updates via Server-Sent Events (SSE); the server MUST push a new or updated recommendation entry to all connected clients whenever a recommendation's status changes
- **FR-014**: When a recommendation reaches FAILED status, the system MUST record and display the specific failure reason type (`GUARDRAIL_VIOLATION` or `TOOL_CALL_ERROR`) in the review tab; internal error detail MUST NOT be exposed
- **FR-012**: The workflow for a given `category + metricName` combination MUST be long-lived and stable. If a signal arrives while that workflow is active (DIAGNOSING, PROPOSING, or AWAITING_REVIEW), the signal MUST replace any previously queued signal. When the active cycle reaches a terminal state, the workflow MUST automatically start a new cycle with the queued signal if one is present.

### Key Entities

- **Analytics Signal**: A named event with a category, metric name, and metric value (e.g., `{category: "outdoor-grills", metric: "abandonment_rate", value: 0.72}`). Triggers the agent pipeline when received.
- **Diagnosis**: The Diagnosis Agent's structured output for one signal. Contains identified root causes and supporting evidence from tool call results. Stored in session memory for the Proposal Agent to consume.
- **Recommendation**: The workflow's persisted output. Contains the diagnosis summary, proposed changes, guardrail screening notes, review status (pending / partially approved / fully approved / expired / failed), failure reason type when status is FAILED (`GUARDRAIL_VIOLATION` or `TOOL_CALL_ERROR`), and full decision history.
- **Proposed Change**: One actionable item within a recommendation targeting a specific platform capability (search ranking, recommendation rule, or promotion). Carries its own status: pending, approved, rejected, or screened by guardrail.

---

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A signal submitted via the UI triggers the full agent pipeline (Diagnosis → Proposal) and produces a recommendation visible in the review tab without any additional steps
- **SC-002**: The topic consumer path is verified via an Akka TestKit integration test that publishes a signal to the mocked topic and confirms the same pipeline is triggered as with the POST endpoint
- **SC-003**: The Proposal Agent demonstrably reads the Diagnosis Agent's output from shared session context — the pipeline handoff is visible in the recommendation content
- **SC-004**: No proposed change is published to the platform without a recorded merchandiser approval, verifiable in the decision history
- **SC-005**: A pending recommendation survives a service restart and remains reviewable with no data loss
- **SC-006**: The complete demo flow — signal in, Diagnosis Agent with tool calls, Proposal Agent with guardrails, review queue, approval, publish — is demonstrable in under 5 minutes

---

## Assumptions

- This system receives only pre-aggregated, threshold-crossing signals from the upstream analytics pipeline; it never processes raw clickstream events. Aggregation and threshold evaluation are the upstream system's responsibility.
- Expected signal volume in production is single digits to low tens per day; the agent pipeline is not designed for high-throughput ingestion.
- The platform's commerce services (search, recommendations, promotions) are simulated for the demo with stub implementations that mirror the real read and write API contracts; both agents call them as tools via HTTP.
- The same platform service endpoints serve two roles: read-only tool calls during agent reasoning, and write calls when publishing approved changes. The downstream services are unaware of the distinction.
- The POST endpoint is the active signal ingestion path for local run and deployment. The topic consumer (`SignalTopicConsumer`) is implemented and tested via Akka TestKit but disabled at runtime via configuration. No external message broker is required to run the demo.
- Guardrail rules are configured statically for the demo (e.g., max discount 30%, excluded categories list); a management UI for guardrail rules is out of scope.
- Merchandiser identity is a simple string name for the demo; full authentication is out of scope.
- The workflow ID is `category + "-" + metricName`. Each workflow is long-lived and handles all signals for that combination. At most one signal is queued at any time — a newer signal always replaces the previously queued one.