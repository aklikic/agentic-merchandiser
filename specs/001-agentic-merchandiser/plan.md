# Implementation Plan: Agentic Merchandiser

**Branch**: `001-agentic-merchandiser` | **Date**: 2026-03-17 | **Spec**: [spec.md](spec.md)

## Summary

An agentic merchandising assistant that reacts to pre-aggregated analytics signals, runs a two-agent diagnosis-and-proposal pipeline orchestrated by a durable workflow, holds recommendations in a human-in-the-loop review queue, and delivers approved changes to downstream platform services via a decoupled Consumer. Guardrails are applied as deployment-time policy across all agents. A simple two-tab web UI drives the demo end-to-end.

**Publishing pattern**: When the merchandiser submits decisions, the workflow records them and ends. An `ApprovedChangesConsumer` subscribes to workflow state changes (`@Consume.FromWorkflow`) and calls the platform stub clients directly for each approved change. The workflow is fully decoupled from downstream delivery with no intermediate topic needed.

---

## Diagrams

### 1. Component Dependencies

```mermaid
flowchart TD
    subgraph ext["External / Out of Scope"]
        UI([Merchandiser UI])
        ANALYTICS_UP([Analytics Pipeline])
        PLATFORM_STUBS([Platform Service Stubs])
    end

    subgraph broker["Message Broker"]
        SIGNALS_TOPIC[(analytics-signals)]
    end

    subgraph api["api/"]
        EP[MerchandiserEndpoint]
    end

    subgraph application["application/"]
        WF[MerchandiserWorkflow]
        DA[DiagnosisAgent]
        PA[ProposalAgent]
        VW[MerchandiserView]
        STC[SignalTopicConsumer]
        ACC[ApprovedChangesConsumer]
    end

    %% Signal ingestion — blue
    UI         -.->|"① POST /api/signals"| EP
    ANALYTICS_UP -.->|"publish"| SIGNALS_TOPIC
    SIGNALS_TOPIC -->|"subscribe"| STC
    EP  -->|"② start(signal)"| WF
    STC -->|"② start(signal)"| WF

    %% Agent pipeline — amber
    WF -->|"③ diagnosisStep"| DA
    DA -.->|"tool calls (read)"| PLATFORM_STUBS
    WF  -->|"④ proposalStep"| PA
    PA -.->|"tool calls (read)"| PLATFORM_STUBS

    %% HITL review — purple
    WF  -->|"projects state"| VW
    UI  -.->|"⑤ GET /api/recommendations"| EP
    EP  -->|"query"| VW
    UI  -.->|"⑥ POST decisions"| EP
    EP  -->|"submitDecision()"| WF

    %% Delivery — green
    WF  -->|"⑦ state → COMPLETED"| ACC
    ACC -.->|"⑧ write approved changes"| PLATFORM_STUBS

    %% Edge colors (0-based declaration order)
    linkStyle 0,1,2,3,4     stroke:#2196F3,stroke-width:2px
    linkStyle 5,6,7,8       stroke:#FF9800,stroke-width:2px
    linkStyle 9,10,11,12,13 stroke:#9C27B0,stroke-width:2px
    linkStyle 14,15         stroke:#4CAF50,stroke-width:2px

    %% External node styling
    style UI             stroke-dasharray:5 5,stroke:#999,fill:#f5f5f5,color:#333
    style ANALYTICS_UP     stroke-dasharray:5 5,stroke:#999,fill:#f5f5f5,color:#333
    style PLATFORM_STUBS  stroke-dasharray:5 5,stroke:#999,fill:#f5f5f5,color:#333

    %% Topic node styling
    style SIGNALS_TOPIC  fill:#FFF9C4,stroke:#F9A825,color:#333
```

---

### 2. Sequence Diagram

```mermaid
sequenceDiagram
    participant UI  as Merchandiser UI
    participant EP  as MerchandiserEndpoint
    participant STC as SignalTopicConsumer
    participant SIG as analytics-signals topic
    participant WF  as MerchandiserWorkflow
    participant DA  as DiagnosisAgent
    participant RS  as Platform Stubs
    participant PA  as ProposalAgent
    participant VW  as MerchandiserView
    participant ACC as ApprovedChangesConsumer

    rect rgb(33,150,243)
        Note over UI,WF: Signal Ingestion (either path)
        UI  ->> EP:  POST /api/signals {category, metricName, metricValue}
        EP  ->> WF:  start(signal) → recommendationId
        EP -->> UI:  201 {recommendationId}
        Note over SIG,WF: (alternative: topic path)
        SIG -->> STC: message
        STC ->> WF:  start(signal)
    end

    rect rgb(255,152,0)
        Note over WF,PA: Agent Pipeline
        WF  ->> DA:  diagnosisStep — invoke(signal)
        DA  ->> RS:  getSearchSettings(category)
        RS -->> DA:  SearchSettings
        DA  ->> RS:  getActivePromotions(category)
        RS -->> DA:  Promotions
        DA  ->> RS:  getRecommendationRules(category)
        RS -->> DA:  RecommendationRules
        DA -->> WF:  Diagnosis {rootCauses, evidenceSummary}
        WF  ->> PA:  proposalStep — invoke(ProposalRequest)
        PA  ->> RS:  getHistoricalPerformance(category)
        RS -->> PA:  HistoricalMetrics
        PA -->> WF:  Proposal {proposedChanges[]}
        WF -->> WF:  status → AWAITING_REVIEW, thenPause()
        WF -->> VW:  state update (projected by View)
    end

    rect rgb(156,39,176)
        Note over UI,WF: HITL Review
        UI  ->> EP:  GET /api/recommendations
        EP  ->> VW:  query pending
        VW -->> EP:  RecommendationEntries
        EP -->> UI:  200 {recommendations[]}
        UI  ->> EP:  POST /api/recommendations/{id}/decisions [{changeId, decision}]
        EP  ->> WF:  submitDecision(decisions)
        WF -->> WF:  record decisions, status → COMPLETED, thenEnd()
        WF -->> VW:  state update (final)
        EP -->> UI:  200 OK
    end

    rect rgb(76,175,80)
        Note over ACC,RS: Decoupled Delivery
        WF -->> ACC: state change (COMPLETED)
        ACC ->> RS:  applyChange(changeType, payload) per approved change
        RS -->> ACC: confirmation
    end

    rect rgb(183,28,28)
        Note over WF,PA: Guardrail Violation (example)
        WF  ->> PA:  proposalStep — invoke(ProposalRequest)
        PA -->> WF:  GuardrailException (unsafe promotion blocked)
        WF -->> WF:  step recovery → failStep
        WF -->> WF:  status → FAILED, thenEnd()
        WF -->> VW:  state update (FAILED)
    end
```

---

### 3. Workflow State Machine

```mermaid
flowchart TD
    START([first start/signal]) --> DIAGNOSING

    DIAGNOSING -->|"diagnosisStep succeeds"| PROPOSING
    PROPOSING  -->|"proposalStep succeeds"| AWAITING_REVIEW

    AWAITING_REVIEW -->|"submitDecision()"| COMPLETED
    AWAITING_REVIEW -->|"expire() timer"| EXPIRED
    DIAGNOSING      -->|"step failure"| FAILED
    PROPOSING       -->|"step failure / guardrail"| FAILED

    COMPLETED -->|"pendingSignal present\nor new start(signal)"| DIAGNOSING
    EXPIRED   -->|"pendingSignal present\nor new start(signal)"| DIAGNOSING
    FAILED    -->|"pendingSignal present\nor new start(signal)"| DIAGNOSING

    QUEUE(["start(signal) while active\n→ stores as pendingSignal\n— newest always wins"])

    DIAGNOSING      -.->|"queue"| QUEUE
    PROPOSING       -.->|"queue"| QUEUE
    AWAITING_REVIEW -.->|"queue"| QUEUE

    style START           fill:#2196F3,color:#fff
    style DIAGNOSING      fill:#FF9800,color:#fff
    style PROPOSING       fill:#FF9800,color:#fff
    style AWAITING_REVIEW fill:#9C27B0,color:#fff
    style COMPLETED       fill:#4CAF50,color:#fff
    style EXPIRED         fill:#B71C1C,color:#fff
    style FAILED          fill:#B71C1C,color:#fff
    style QUEUE           fill:#FFF9C4,stroke:#F9A825,color:#333
```

---

## Technical Context

**Language/Version**: Java 21
**Primary Dependencies**: Akka SDK 3.4+, LLM provider via Akka AI integration
**Storage**: Akka built-in (workflow durable state, view projections) — no external database
**Testing**: JUnit 5, Akka TestKit (`TestKitSupport`, `TestModelProvider`)
**Target Platform**: JVM / Akka Cloud (linux/amd64)
**Project Type**: web-service
**Performance Goals**: Low-throughput — single digits to low tens of signals per day; agent pipeline 5–20 s per signal (LLM-bound)
**Constraints**: Workflow state survives restarts; no raw clickstream ingestion; at most one active pipeline per category
**Scale/Scope**: Demo — single merchandiser, fixture data for platform service stubs

---

## Constitution Check

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Akka SDK First | ✅ | All components use Akka SDK primitives |
| I.b. API Contracts | ✅ | `contracts/http-api.md` + `contracts/openapi.yaml` generated below |
| II. Guardrails as Policy | ✅ | `PromotionSafetyGuard` via `application.conf`; no guardrail step or agent |
| III. External Delivery | ✅ | `ApprovedChangesConsumer` @Consume.FromWorkflow calls platform stubs directly; workflow decoupled from delivery |
| III.b. Consumer vs View | ✅ | `MerchandiserView` for querying; `ApprovedChangesConsumer` for delivery side effects |
| IV. No Redundant Entity | ✅ | `MerchandiserWorkflow.State` IS the recommendation; no sibling entity |
| V. Design Decisions Surfaced | ✅ | Publishing pattern surfaced and decided |
| VI. ESE vs KVE | ✅ | No standalone entity; workflow owns all state |
| Simplicity | ✅ | No unnecessary abstractions; stubs return fixture data |

---

## Project Structure

### Documentation (this feature)

```text
specs/001-agentic-merchandiser/
├── spec.md
├── research.md
├── data-model.md
├── plan.md              ← this file
├── contracts/
│   ├── http-api.md
│   └── openapi.yaml
└── tasks.md             ← /akka.tasks (not yet)
```

### Source Code

```text
src/main/java/com/example/
├── domain/
│   ├── AnalyticsSignal.java          # record: category, metricName, metricValue, receivedAt
│   ├── Diagnosis.java                # record: rootCauses, evidenceSummary
│   ├── ProposedChange.java           # record: changeId, type, description, projectedImpact, status, rejectionReason
│   ├── ReviewDecision.java           # record: changeId, decision, reason
│   └── enums/
│       ├── ChangeType.java           # SEARCH_RANKING | RECOMMENDATION_RULE | PROMOTION
│       ├── ChangeStatus.java         # PENDING | APPROVED | REJECTED
│       ├── DecisionType.java         # APPROVED | REJECTED
│       └── RecommendationStatus.java # DIAGNOSING | PROPOSING | AWAITING_REVIEW | COMPLETED | EXPIRED | FAILED
│
├── application/
│   ├── MerchandiserWorkflow.java     # Workflow<State> — orchestrates pipeline, HITL, expiry
│   ├── DiagnosisAgent.java           # Agent — tool-based category analysis
│   ├── ProposalAgent.java            # Agent — session-aware change proposals
│   ├── MerchandiserView.java         # View — @Consume.FromWorkflow, queryable recommendations
│   ├── SignalTopicConsumer.java      # Consumer — @Consume.FromTopic("analytics-signals")
│   ├── ApprovedChangesConsumer.java  # Consumer — @Consume.FromWorkflow, calls platform stubs directly
│   ├── guardrails/
│   │   └── PromotionSafetyGuard.java # TextGuardrail — policy class, never called from app code
│   └── platform/
│       ├── SearchClient.java
│       ├── PromotionsClient.java
│       └── RecommendationsClient.java
│
└── api/
    └── MerchandiserEndpoint.java     # @HttpEndpoint — signals, recommendations, decisions, UI

src/main/resources/
├── application.conf                  # Guardrail config, LLM model, expiry timeout
└── static/
    └── index.html                    # Two-tab demo UI

src/test/java/com/example/
├── application/
│   ├── MerchandiserWorkflowTest.java
│   ├── DiagnosisAgentTest.java
│   └── ProposalAgentTest.java
└── api/
    └── MerchandiserEndpointIntegrationTest.java
```

---

## Component Details

### Workflows

#### MerchandiserWorkflow

**Component ID**: `merchandiser-workflow`
**Type**: `Workflow<MerchandiserWorkflow.State>`
**Decision**: Workflow state IS the recommendation (Constitution Principle IV). No sibling entity.

**Workflow ID**: `category + "-" + metricName` (e.g. `"outdoor-grills-abandonment_rate"`). Stable and long-lived — the same instance handles all signals for that combination indefinitely.

**State record**:
```
State(workflowId, signal, pendingSignal, diagnosis, proposedChanges,
      status, failureReason, cycleStartedAt, expiresAt)
```

**Commands**:

| Method | Parameter | Returns | Behaviour |
|--------|-----------|---------|-----------|
| `start` | `AnalyticsSignal` | `Effect<String>` (workflowId) | If idle/terminal: begin new cycle → DIAGNOSING. If active: store signal as `pendingSignal`, replacing any previously queued signal. |
| `submitDecision` | `List<ReviewDecision>` | `Effect<Done>` | Only valid in `AWAITING_REVIEW`. Records decisions → COMPLETED. If `pendingSignal` present, immediately starts next cycle. |
| `expire` | — | `Effect<Done>` | Only valid in `AWAITING_REVIEW`. Transitions to EXPIRED. If `pendingSignal` present, immediately starts next cycle. |

**Steps** (execution order):

| Step | Calls | Timeout | Recovery | Next |
|------|-------|---------|----------|------|
| `diagnosisStep` | `DiagnosisAgent::diagnose` | 60 s | `maxRetries(1).failoverTo(failStep)` | `proposalStep` |
| `proposalStep` | `ProposalAgent::propose` | 60 s | `maxRetries(1).failoverTo(failStep)` | `thenPause()` |
| `failStep` | — | — | — | `thenEnd()` (FAILED) |

**Expiry timer**: Scheduled in `start()` command handler via `TimerScheduler`. Invokes `MerchandiserWorkflow::expire` after configurable period (default 48 h). Guard in `expire()` ignores call if status ≠ `AWAITING_REVIEW`.

**Session ID strategy**: `commandContext().workflowId()` (= `category-metricName`) — shared with both agents so the Proposal Agent reads the Diagnosis from session memory. Note: session memory accumulates across cycles; the system prompt instructs agents to reason only from the current signal context.

---

### Agents

#### DiagnosisAgent

**Component ID**: `diagnosis-agent`
**Command**: `Effect<Diagnosis> diagnose(AnalyticsSignal signal)`
**Response**: `responseConformsTo(Diagnosis.class)`
**Session**: `workflowId()` (shared with ProposalAgent)
**Guarded by policy**: see `application.conf`

**System prompt**:
```
You are a merchandising diagnosis specialist. Analyze the provided analytics signal
for the given product category. Use your tools to retrieve current search settings,
active promotions, and recommendation rules. Identify 1-3 specific root causes for
the observed metric anomaly, supported by evidence from the tool results.
Return a concise, factual diagnosis — do not speculate beyond what the data shows.
```

**Function tools**:

| Tool | Signature | Calls |
|------|-----------|-------|
| `getSearchSettings` | `(String category) → SearchSettings` | `SearchClient` |
| `getActivePromotions` | `(String category) → List<Promotion>` | `PromotionsClient` |
| `getRecommendationRules` | `(String category) → List<RecommendationRule>` | `RecommendationsClient` |

---

#### ProposalAgent

**Component ID**: `proposal-agent`
**Command**: `Effect<Proposal> propose(ProposalRequest request)` where `ProposalRequest(category, signalSummary)`
**Response**: `responseConformsTo(Proposal.class)` where `Proposal(List<ProposedChange> changes)`
**Session**: `workflowId()` (shared with DiagnosisAgent — reads diagnosis from session memory)
**Guarded by policy**: see `application.conf`

**System prompt**:
```
You are a merchandising proposal specialist. The diagnosis from this session describes
root causes for an analytics anomaly in a product category. Propose 2-3 specific
corrective changes to resolve the identified issues. For each change specify:
- type: one of SEARCH_RANKING, RECOMMENDATION_RULE, or PROMOTION
- description: a plain-language description of exactly what to change
- projectedImpact: an estimated effect on key metrics (e.g. "estimated +8% click-through")
Be conservative and precise. Do not propose promotion discounts exceeding 30%.
```

**Function tools**:

| Tool | Signature | Calls |
|------|-----------|-------|
| `getHistoricalPerformance` | `(String category) → HistoricalMetrics` | `RecommendationsClient` |

---

### Guardrails (Policy — not flow components)

**Class**: `application/guardrails/PromotionSafetyGuard.java` implements `TextGuardrail`

Inspects model response text for promotion changes that violate business rules (discount ceiling, excluded categories). Throws `GuardrailException` on violation. Never instantiated or called from application code — managed entirely by the Akka runtime.

**`application.conf`**:
```hocon
akka.javasdk.agent.guardrails {
  "promotion-safety" {
    class = "com.example.application.guardrails.PromotionSafetyGuard"
    agents = ["*"]
    category = CUSTOM
    use-for = ["model-response"]
    report-only = false
  }
}

akka.javasdk.agent.model {
  provider = openai
  model = "gpt-4o"
}

com.example.expiry-hours = 48
```

**Failure handling**: `GuardrailException` propagates to the calling workflow step. Step recovery (`maxRetries(1).failoverTo(failStep)`) transitions the workflow to `FAILED`. The `MerchandiserView` reflects `FAILED` status. The HTTP API returns a generic "pipeline failed safety screening" message — no policy detail exposed.

---

### Consumers

#### SignalTopicConsumer

**Component ID**: `signal-topic-consumer`
**Annotation**: `@Consume.FromTopic("analytics-signals")`
**Handler**: `Effect onSignal(AnalyticsSignal signal)`
- Derives `workflowId = signal.category() + "-" + signal.metricName()`
- Calls `componentClient.forWorkflow(workflowId).method(MerchandiserWorkflow::start).invoke(signal)`
- Returns `effects().done()`
- **Disabled at runtime** via `application.conf` (`akka.javasdk.consumer.signal-topic-consumer.enabled = false`). Active only in Akka TestKit integration tests.

#### ApprovedChangesConsumer

**Component ID**: `approved-changes-consumer`
**Annotation**: `@Consume.FromWorkflow(MerchandiserWorkflow.class)`
**Handler**: `Effect onUpdate(MerchandiserWorkflow.State state)`
- Ignores all states except `COMPLETED`
- For each `ProposedChange` where `status == APPROVED`, routes by `change.type()` and calls the appropriate platform stub (`SearchClient`, `PromotionsClient`, or `RecommendationsClient`)
- Returns `effects().done()`

---

### Views

#### MerchandiserView

**Component ID**: `merchandiser-view`
**Annotation**: `@Consume.FromWorkflow(MerchandiserWorkflow.class)` on `TableUpdater`
**Table**: `recommendation_entries`
**Row**: `RecommendationEntry(workflowId, category, metricName, metricValue, diagnosisSummary, proposedChanges, status, failureReason, hasPendingSignal, cycleStartedAt)`

**Query methods**:

| Method | SQL | Use |
|--------|-----|-----|
| `getPending()` | `SELECT * AS entries FROM recommendation_entries WHERE status = 'AWAITING_REVIEW'` | Review tab list |
| `getAll()` | `SELECT * AS entries FROM recommendation_entries ORDER BY cycleStartedAt DESC` | Full history |
| `getById(String id)` | `SELECT * FROM recommendation_entries WHERE workflowId = :id` | Detail view / SSE seed |

---

### Endpoints

#### MerchandiserEndpoint

**Base path**: `/api` + `/` (UI)
**ACL**: `@Acl(allow = @Acl.Matcher(principal = Acl.Principal.ALL))`

| Method | Path | Handler | Request | Response |
|--------|------|---------|---------|----------|
| `POST` | `/api/signals` | `submitSignal` | `SignalRequest` | `201 SignalResponse` |
| `GET` | `/api/recommendations` | `listRecommendations` | — | `200 RecommendationListResponse` |
| `GET` | `/api/recommendations/events` | `streamRecommendations` | — | `200 text/event-stream` (SSE) |
| `GET` | `/api/recommendations/{id}` | `getRecommendation` | — | `200 RecommendationResponse` |
| `POST` | `/api/recommendations/{id}/decisions` | `submitDecisions` | `DecisionsRequest` | `200 Done` |
| `GET` | `/` | `serveUi` | — | `200 text/html` |

**Note**: Fixed paths (`/api/recommendations` and `/api/recommendations/events`) are declared before path-parameter routes (`/api/recommendations/{id}`).

**API types** (inner records on endpoint, not domain types):

```
SignalRequest(String category, String metricName, double metricValue)
SignalResponse(String recommendationId)
RecommendationListResponse(List<RecommendationEntry> entries)
RecommendationResponse(RecommendationEntry entry)
DecisionsRequest(List<DecisionItem> decisions)
DecisionItem(String changeId, String decision, String reason)
```

---

## Platform Stub Clients

Simple Java classes with hardcoded fixture data. No Akka component annotations. Registered via `ServiceSetup` for dependency injection.

| Class | Read methods (used as `@FunctionTool`) | Write methods (called by `ApprovedChangesConsumer`) |
|-------|----------------------------------------|------------------------------------------------------|
| `SearchClient` | `getSettings(category) → SearchSettings` | `applyRankingChange(category, description) → Done` |
| `PromotionsClient` | `getActivePromotions(category) → List<Promotion>` | `applyPromotionChange(category, description) → Done` |
| `RecommendationsClient` | `getRecommendationRules(category) → List<RecommendationRule>` | `applyRecommendationChange(category, description) → Done` |
| `AnalyticsClient` | `getHistoricalPerformance(category) → HistoricalMetrics` | — |

---

## Complexity Tracking

No constitution violations. All principles satisfied.
