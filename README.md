# Agentic Merchandiser

A demo of an agentic eCommerce system built with [Akka](https://doc.akka.io/). When an analytics pipeline detects a metric anomaly (e.g. high cart abandonment), it triggers a two-agent pipeline: a **DiagnosisAgent** inspects live search, promotion, and recommendation settings to identify root causes, then a **ProposalAgent** reads the diagnosis from shared session memory and proposes corrective changes. A merchandiser reviews and approves or rejects each proposal via the UI. Approved changes are delivered to downstream platform services. A promotion safety guardrail blocks any proposal that exceeds the configured discount ceiling.

The workflow is durable — it survives restarts, queues signals that arrive during an active cycle, and expires recommendations that are left unreviewed.

---

## Running locally

### Prerequisites

- Java 21+
- Maven 3.9+
- [Akka CLI](https://doc.akka.io/reference/cli/index.html)
- An OpenAI API key

### 1. Set your API key

```shell
export OPENAI_API_KEY=sk-...
```

### 2. Start the service

```shell
mvn compile exec:java
```

The service starts on `http://localhost:9000`.

### 3. (Optional) Open the local console

In a separate terminal:

```shell
akka local console
```

Navigate to [http://localhost:9889](http://localhost:9889) to monitor your locally running service.

### 4. Open the UI

Navigate to [http://localhost:9000](http://localhost:9000) in your browser. The UI has two tabs:

- **Signal** — submit an analytics signal to trigger the agent pipeline
- **Review** — see live recommendations and approve or reject proposed changes

---

## Using the demo

### Trigger the happy path

Submit a signal on the **Signal** tab:

| Field | Value |
|---|---|
| Category | `outdoor-grills` |
| Metric name | `abandonment_rate` |
| Metric value | `0.72` |

The pipeline runs automatically. Switch to the **Review** tab — within a few seconds the recommendation appears in `AWAITING_REVIEW` status with the diagnosis summary and proposed changes. Approve or reject each change individually.

### Trigger a guardrail violation

In `src/main/resources/application.conf`, lower the discount ceiling:

```hocon
discount-ceiling-percent = 5
```

Restart the service and submit another signal. The ProposalAgent will almost certainly suggest a promotion above 5% — the guardrail blocks it and the recommendation appears as `FAILED` with reason `GUARDRAIL_VIOLATION`. Restore to `30` for normal operation.

---

## Usage

### API Reference

Base URL: `http://localhost:9000`

#### Submit a signal

```shell
curl -X POST http://localhost:9000/api/signals \
  -H "Content-Type: application/json" \
  -d '{"category":"outdoor-grills","metricName":"abandonment_rate","metricValue":0.72}'
```

Response `201 Created`:
```json
{
  "recommendationId": "outdoor-grills-1710678400000"
}
```

#### List all recommendations

```shell
curl http://localhost:9000/api/recommendations
```

Response `200 OK`:
```json
{
  "entries": [
    {
      "recommendationId": "outdoor-grills-1710678400000",
      "category": "outdoor-grills",
      "metricName": "abandonment_rate",
      "metricValue": 0.72,
      "diagnosisSummary": "Search facets are misconfigured for this category; active 10% promotion is underperforming vs. historical baseline.",
      "proposedChanges": [
        {
          "changeId": "c1a2b3c4-d5e6-7890-abcd-ef1234567890",
          "type": "SEARCH_RANKING",
          "description": "Boost top-3 results by price relevance score for compact outdoor grills",
          "projectedImpact": "Estimated +12% click-through on first page results",
          "status": "PENDING",
          "rejectionReason": null
        }
      ],
      "status": "AWAITING_REVIEW",
      "createdAt": "2026-03-17T10:00:00Z"
    }
  ]
}
```

#### Get a single recommendation

```shell
curl http://localhost:9000/api/recommendations/outdoor-grills-1710678400000
```

Response `200 OK`:
```json
{
  "entry": { "...": "same shape as entries[] above" }
}
```

#### Submit decisions (approve / reject)

Partial decisions are allowed — approve one change, reject another in the same request.

```shell
curl -X POST http://localhost:9000/api/recommendations/outdoor-grills-1710678400000/decisions \
  -H "Content-Type: application/json" \
  -d '{
    "decisions": [
      {"changeId": "c1a2b3c4-d5e6-7890-abcd-ef1234567890", "decision": "APPROVED", "reason": null},
      {"changeId": "d2e3f4a5-b6c7-8901-bcde-f12345678901", "decision": "REJECTED", "reason": "Budget freeze until Q2"}
    ]
  }'
```

Response `200 OK`: `{}`

#### Stream recommendation updates (SSE)

```shell
curl -N http://localhost:9000/api/recommendations/events
```

The server pushes a new event whenever any recommendation status changes.

### Configuration

All keys live in `src/main/resources/application.conf`:

| Key | Default | Description |
|---|---|---|
| `com.example.discount-ceiling-percent` | `30` | Maximum discount (%) the guardrail allows in any proposal |
| `com.example.expiry-hours` | `48` | Hours a recommendation waits in `AWAITING_REVIEW` before auto-expiring |
| `akka.javasdk.agent.model.provider` | `openai` | LLM provider |
| `akka.javasdk.agent.model.model` | `gpt-4o` | Model used by both agents |

---

## Running tests

```shell
mvn test          # unit tests
mvn verify        # unit + integration tests
```

---

## Architecture

### Components

| Class | Akka Type | Responsibility |
|---|---|---|
| `MerchandiserWorkflow` | Workflow | Orchestrates the diagnosis → proposal pipeline, HITL pause, expiry timer, and signal queuing |
| `DiagnosisAgent` | Agent | Calls platform read tools to identify root causes for an analytics anomaly |
| `ProposalAgent` | Agent | Reads diagnosis from shared session memory and proposes 2–3 corrective changes |
| `MerchandiserView` | View | Projects workflow state into a queryable `recommendation_entries` table |
| `SignalTopicConsumer` | Consumer | Subscribes to `analytics-signals` topic; disabled at runtime, active in integration tests |
| `ApprovedChangesConsumer` | Consumer | Subscribes to workflow state changes; calls platform stubs for each approved change |
| `MerchandiserEndpoint` | HTTP Endpoint | REST API for signals, recommendations, and decisions; serves the demo UI |
| `PromotionSafetyGuard` | Guardrail (policy) | Intercepts model responses and blocks unsafe promotion content; configured in `application.conf` |

### Data Model

- **`AnalyticsSignal`** — pre-aggregated threshold-crossing event from the upstream pipeline (`category`, `metricName`, `metricValue`, `receivedAt`)
- **`Diagnosis`** — `DiagnosisAgent` structured output: `rootCauses` (list) and `evidenceSummary` (string); written to session memory for `ProposalAgent` to consume
- **`ProposedChange`** — single corrective action: `changeId`, `type` (`SEARCH_RANKING` / `RECOMMENDATION_RULE` / `PROMOTION`), `description`, `projectedImpact`, `status`, `rejectionReason`
- **`ReviewDecision`** — merchandiser's decision on one change: `changeId`, `decision` (`APPROVED` / `REJECTED`), optional `reason`
- **`MerchandiserWorkflow.State`** — the recommendation itself (no sibling entity); workflow ID = `category-metricName`; fields: `signal`, `pendingSignal`, `diagnosis`, `proposedChanges`, `status`, `failureReason`, `cycleStartedAt`, `expiresAt`
- **`RecommendationEntry`** — view row projected from workflow state; query result shape returned by the API

Status values: `DIAGNOSING → PROPOSING → AWAITING_REVIEW → COMPLETED | EXPIRED | FAILED`

Failure reasons: `GUARDRAIL_VIOLATION` | `TOOL_CALL_ERROR`

### Diagrams

#### Component Dependencies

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

    UI         -.->|"① POST /api/signals"| EP
    ANALYTICS_UP -.->|"publish"| SIGNALS_TOPIC
    SIGNALS_TOPIC -->|"subscribe"| STC
    EP  -->|"② start(signal)"| WF
    STC -->|"② start(signal)"| WF

    WF -->|"③ diagnosisStep"| DA
    DA -.->|"tool calls (read)"| PLATFORM_STUBS
    WF  -->|"④ proposalStep"| PA
    PA -.->|"tool calls (read)"| PLATFORM_STUBS

    WF  -->|"projects state"| VW
    UI  -.->|"⑤ GET /api/recommendations"| EP
    EP  -->|"query"| VW
    UI  -.->|"⑥ POST decisions"| EP
    EP  -->|"submitDecision()"| WF

    WF  -->|"⑦ state → COMPLETED"| ACC
    ACC -.->|"⑧ write approved changes"| PLATFORM_STUBS

    linkStyle 0,1,2,3,4     stroke:#2196F3,stroke-width:2px
    linkStyle 5,6,7,8       stroke:#FF9800,stroke-width:2px
    linkStyle 9,10,11,12,13 stroke:#9C27B0,stroke-width:2px
    linkStyle 14,15         stroke:#4CAF50,stroke-width:2px

    style UI             stroke-dasharray:5 5,stroke:#999,fill:#f5f5f5,color:#333
    style ANALYTICS_UP   stroke-dasharray:5 5,stroke:#999,fill:#f5f5f5,color:#333
    style PLATFORM_STUBS stroke-dasharray:5 5,stroke:#999,fill:#f5f5f5,color:#333
    style SIGNALS_TOPIC  fill:#FFF9C4,stroke:#F9A825,color:#333
```

#### Sequence Diagram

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

#### Workflow State Machine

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

### Design Decisions

| Decision | Rationale |
|---|---|
| Shared session ID for agent handoff | DiagnosisAgent and ProposalAgent share `workflowId` as session ID; ProposalAgent reads the diagnosis from session memory without the workflow passing it explicitly — makes the session memory story visible in the demo |
| `@FunctionTool` for platform integration | The LLM decides when and which tools to invoke during reasoning; stub clients return realistic fixture data that mirrors the platform contract |
| `responseConformsTo()` for structured responses | Generates a JSON schema from the record class; the model conforms without manual JSON instructions in the system prompt |
| Guardrails as deployment-time policy | `PromotionSafetyGuard` (`TextGuardrail`) configured in `application.conf` and applied to all agents; no workflow step or guardrail agent needed — keeps agent code clean of safety concerns |
| `thenPause()` for HITL | Workflow state persists durably while paused, surviving restarts; the review API forwards decisions to the workflow command handler |
| Dual signal ingestion (POST + topic) | Both paths derive the same workflow ID and call the same `start()` command, guaranteeing identical pipeline behaviour regardless of ingestion path |
| View from workflow state | `MerchandiserView` `@Consume.FromWorkflow` projects state into a queryable table; no sibling entity (Constitution Principle IV) |
| Timer-based expiry | `TimerScheduler` schedules a single-shot `expire()` call; idempotency check (`if status != AWAITING_REVIEW, ignore`) prevents late-firing timers from affecting completed recommendations |

---

## Deployment

```shell
# Build the container image
akka build image

# Push and deploy to the Akka platform
akka services deploy agentic-merchandiser <image>:<tag> --push \
  --secret-env OPENAI_API_KEY=openai-key/value

# View deployment logs
akka services logs agentic-merchandiser

# Create a public HTTP route
akka routes create agentic-merchandiser-route \
  --hostname <your-hostname> \
  --path / \
  --service agentic-merchandiser
```

---

## Development

### Project Structure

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
│   ├── ApprovedChangesConsumer.java  # Consumer — @Consume.FromWorkflow, calls platform stubs
│   ├── guardrails/
│   │   └── PromotionSafetyGuard.java # TextGuardrail — policy class, managed by Akka runtime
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

## Specification & design process

This project was designed using the **Akka SDD (Spec-Driven Development)** workflow, a structured process for building Akka services incrementally with AI assistance. See the [Akka SDD documentation](https://doc.akka.io/sdk/spec-driven-development.html) for a full description of the process.

The full feature specification lives in [`specs/001-agentic-merchandiser/`](specs/001-agentic-merchandiser/) and includes:

| Artifact | Description |
|---|---|
| [`spec.md`](specs/001-agentic-merchandiser/spec.md) | Feature specification — user stories, success criteria, scope |
| [`plan.md`](specs/001-agentic-merchandiser/plan.md) | Implementation plan — component diagrams, architecture decisions |
| [`data-model.md`](specs/001-agentic-merchandiser/data-model.md) | Domain model — records, enumerations, state machine |
| [`research.md`](specs/001-agentic-merchandiser/research.md) | Technical decisions and rationale |
| [`diagrams.md`](specs/001-agentic-merchandiser/diagrams.md) | Component graph, sequence diagram, workflow state machine |
| [`contracts/http-api.md`](specs/001-agentic-merchandiser/contracts/http-api.md) | Full HTTP API contract with example requests and responses |
| [`tasks.md`](specs/001-agentic-merchandiser/tasks.md) | Ordered task breakdown used to drive implementation |

The SDD process follows these phases:

1. `/akka.specify` — write the feature spec from a natural language description
2. `/akka.clarify` — resolve ambiguities before planning
3. `/akka.plan` — generate architecture, data model, and contracts
4. `/akka.tasks` — break the plan into an ordered task list
5. `/akka.implement` — execute the tasks with step-by-step approval
6. `/akka.build` — compile, test, and run locally