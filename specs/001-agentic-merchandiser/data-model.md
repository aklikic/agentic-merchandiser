# Data Model: Agentic Merchandiser

## AnalyticsSignal

Input payload received from the upstream analytics pipeline. Pre-aggregated — represents a threshold-crossing event, never raw clickstream.

| Field       | Type    | Description                                              | Constraints          |
|-------------|---------|----------------------------------------------------------|----------------------|
| category    | String  | Product category identifier (e.g. `"outdoor-grills"`)   | Required, non-empty  |
| metricName  | String  | Metric that crossed threshold (e.g. `"abandonment_rate"`)| Required             |
| metricValue | double  | Current metric value (e.g. `0.72`)                      | Required             |
| receivedAt  | Instant | Timestamp when signal was received by this system        | Set on ingestion     |

---

## Diagnosis

Structured output produced by `DiagnosisAgent`. Written to session memory; read by `ProposalAgent` via shared session ID.

| Field           | Type         | Description                                                          |
|-----------------|--------------|----------------------------------------------------------------------|
| rootCauses      | List<String> | Identified root causes (e.g. `["poor facet config", "weak promo"]`) |
| evidenceSummary | String       | Plain-language summary of what the tool call results revealed        |

---

## ProposedChange

A single corrective action targeting one platform capability. Part of `MerchandiserWorkflow.State`.

| Field           | Type         | Description                                             | Constraints      |
|-----------------|--------------|---------------------------------------------------------|------------------|
| changeId        | String       | UUID, unique within a recommendation cycle              | Required         |
| type            | ChangeType   | `SEARCH_RANKING`, `RECOMMENDATION_RULE`, `PROMOTION`   | Required         |
| description     | String       | Plain-language description of the proposed change       | Required         |
| projectedImpact | String       | Agent's projected effect on key metrics                 | Required         |
| status          | ChangeStatus | `PENDING`, `APPROVED`, `REJECTED`                      | Default: PENDING |
| rejectionReason | String       | Optional reason when status = `REJECTED`               | Optional         |

---

## ReviewDecision

A merchandiser's decision on one `ProposedChange`. Submitted via the review API.

| Field    | Type         | Description                         |
|----------|--------------|-------------------------------------|
| changeId | String       | ID of the `ProposedChange`          |
| decision | DecisionType | `APPROVED` or `REJECTED`           |
| reason   | String       | Optional reason (rejection context) |

---

## MerchandiserWorkflow.State  *(the Recommendation)*

The durable workflow state. This **is** the recommendation — no separate entity exists.

**Workflow ID** = `category + "-" + metricName` (e.g. `"outdoor-grills-abandonment_rate"`). Stable and permanent — the same workflow instance handles all signals for that category+metric combination over its lifetime.

| Field            | Type                  | Description                                                              | Constraints                         |
|------------------|-----------------------|--------------------------------------------------------------------------|-------------------------------------|
| workflowId       | String                | `category + "-" + metricName` — serves as the recommendation identifier | Immutable (= Akka workflow ID)      |
| signal           | AnalyticsSignal       | The signal driving the current pipeline cycle                            | Reset at the start of each cycle    |
| pendingSignal    | AnalyticsSignal       | Next queued signal; replaces any previously queued signal on arrival     | `null` if nothing queued            |
| diagnosis        | Diagnosis             | DiagnosisAgent output (`null` until DIAGNOSING completes)               | Reset at the start of each cycle    |
| proposedChanges  | List<ProposedChange>  | ProposalAgent output (empty until PROPOSING completes)                  | Reset at the start of each cycle    |
| status           | RecommendationStatus  | Current workflow execution status                                        | See state machine below             |
| failureReason    | FailureReason         | Set when status = `FAILED`; `null` otherwise                            | `GUARDRAIL_VIOLATION` or `TOOL_CALL_ERROR` |
| cycleStartedAt   | Instant               | When the current pipeline cycle began                                    | Reset at the start of each cycle    |
| expiresAt        | Instant               | Review-window deadline for the current cycle                            | Reset at the start of each cycle    |

---

## State Machine

The workflow is **long-lived**. When a pipeline cycle reaches a terminal state, it checks for a `pendingSignal` and immediately starts the next cycle if one exists. Otherwise it remains in the terminal state until a new `start()` command arrives.

```
[first start(signal)] ──────────────────────────────────────────► DIAGNOSING
                                                                       │
                         ┌─────────────────────────────────────────────┘
                         │ (auto-start pendingSignal if present,
                         │  or stay in terminal until next start())
                         │
COMPLETED ───────────────┤
EXPIRED   ───────────────┤
FAILED    ───────────────┘

DIAGNOSING ──diagnosisStep──► PROPOSING ──proposalStep──► AWAITING_REVIEW
     │                            │                              │
  failure                      failure                   submitDecision()
     │                            │                              │
     ▼                            ▼                              ▼
   FAILED                       FAILED                      COMPLETED
                                                    expire() │
                                                             ▼
                                                          EXPIRED
```

### start() command behaviour

| Current status | Action |
|----------------|--------|
| First call (no prior state) | Begin pipeline cycle immediately → DIAGNOSING |
| `COMPLETED`, `EXPIRED`, `FAILED` | Reset cycle fields, begin immediately → DIAGNOSING |
| `DIAGNOSING`, `PROPOSING`, `AWAITING_REVIEW` | Store signal as `pendingSignal`, replacing any existing queued signal |

### RecommendationStatus values

| Status          | Meaning                                                               |
|-----------------|-----------------------------------------------------------------------|
| DIAGNOSING      | DiagnosisAgent is running                                             |
| PROPOSING       | ProposalAgent is running                                              |
| AWAITING_REVIEW | Workflow paused; waiting for merchandiser decision                    |
| COMPLETED       | Decisions recorded; `ApprovedChangesConsumer` handles delivery        |
| EXPIRED         | Review timeout elapsed; no changes published                          |
| FAILED          | Unrecoverable error; see `failureReason`                             |

### FailureReason values

| Value                | Cause                                          |
|----------------------|------------------------------------------------|
| `GUARDRAIL_VIOLATION`| Proposal Agent response blocked by guardrail   |
| `TOOL_CALL_ERROR`    | Diagnosis Agent tool call failed after retries |

---

## MerchandiserView Row  *(RecommendationEntry)*

Query row projected from workflow state. At most one row per `workflowId` (= category+metricName). Always reflects the current cycle.

| Field            | Type                  | Description                                                      |
|------------------|-----------------------|------------------------------------------------------------------|
| workflowId       | String                | `category-metricName` — the stable recommendation identifier     |
| category         | String                | Product category from the signal                                 |
| metricName       | String                | Triggering metric name                                           |
| metricValue      | double                | Triggering metric value for the current cycle                    |
| diagnosisSummary | String                | `evidenceSummary` from Diagnosis (`null` until PROPOSING)       |
| proposedChanges  | List<ProposedChange>  | Current proposed changes with statuses                           |
| status           | RecommendationStatus  | Current workflow status                                          |
| failureReason    | FailureReason         | Set only when status = FAILED; `null` otherwise                 |
| hasPendingSignal | boolean               | `true` if a signal is queued for the next cycle                 |
| cycleStartedAt   | Instant               | When the current cycle started                                   |

---

## Enumerations

```
ChangeType:           SEARCH_RANKING | RECOMMENDATION_RULE | PROMOTION
ChangeStatus:         PENDING | APPROVED | REJECTED
DecisionType:         APPROVED | REJECTED
FailureReason:        GUARDRAIL_VIOLATION | TOOL_CALL_ERROR
RecommendationStatus: DIAGNOSING | PROPOSING | AWAITING_REVIEW | COMPLETED | EXPIRED | FAILED
```
