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

### 2. Start the Akka local runtime

```shell
akka local start
```

### 3. Start the service

```shell
mvn compile exec:java
```

The service starts on `http://localhost:9000` (proxied through the local runtime at `http://localhost:9889`).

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

### HTTP API (curl)

```shell
# Submit a signal
curl -X POST http://localhost:9000/api/signals \
  -H "Content-Type: application/json" \
  -d '{"category":"outdoor-grills","metricName":"abandonment_rate","metricValue":0.72}'

# List all recommendations
curl http://localhost:9000/api/recommendations

# Approve a change (replace IDs)
curl -X POST http://localhost:9000/api/recommendations/{workflowId}/decisions \
  -H "Content-Type: application/json" \
  -d '{"changeId":"{changeId}","decision":"APPROVED","reason":""}'
```

---

## Running tests

```shell
mvn test          # unit tests
mvn verify        # unit + integration tests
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
| [`contracts/platform-tools.md`](specs/001-agentic-merchandiser/contracts/platform-tools.md) | Platform stub API contracts and fixture data |
| [`tasks.md`](specs/001-agentic-merchandiser/tasks.md) | Ordered task breakdown used to drive implementation |

The SDD process follows these phases:

1. `/akka.specify` — write the feature spec from a natural language description
2. `/akka.clarify` — resolve ambiguities before planning
3. `/akka.plan` — generate architecture, data model, and contracts
4. `/akka.tasks` — break the plan into an ordered task list
5. `/akka.implement` — execute the tasks with step-by-step approval
6. `/akka.build` — compile, test, and run locally