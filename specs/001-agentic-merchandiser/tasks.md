# Tasks: Agentic Merchandiser

**Input**: Design documents from `specs/001-agentic-merchandiser/`
**Spec**: [spec.md](spec.md) | **Plan**: [plan.md](plan.md) | **Data model**: [data-model.md](data-model.md)
**Contracts**: [contracts/](contracts/) | **Research**: [research.md](research.md)

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no shared dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2, US3)
- Exact file paths per task

---

## Phase 1: Setup

**Purpose**: Rename skeleton project and create the ServiceSetup bootstrap required for dependency injection of platform stub clients.

- [ ] T001 Update `pom.xml` — set `artifactId` to `agentic-merchandiser` and `mainClass` to `com.example.Bootstrap`
- [ ] T002 Create `src/main/java/com/example/Bootstrap.java` — implements `ServiceSetup`, registers `SearchClient`, `PromotionsClient`, `RecommendationsClient`, `AnalyticsClient` as singletons for DI; run `mvn compile` to confirm

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Domain records, enumerations, and platform stub clients that every component depends on.

**⚠️ CRITICAL**: No user story work can begin until this phase is complete.

### Domain Enumerations (all parallelizable)

- [ ] T003 [P] Create `src/main/java/com/example/domain/enums/ChangeType.java` — enum `SEARCH_RANKING | RECOMMENDATION_RULE | PROMOTION`
- [ ] T004 [P] Create `src/main/java/com/example/domain/enums/ChangeStatus.java` — enum `PENDING | APPROVED | REJECTED`
- [ ] T005 [P] Create `src/main/java/com/example/domain/enums/DecisionType.java` — enum `APPROVED | REJECTED`
- [ ] T006 [P] Create `src/main/java/com/example/domain/enums/RecommendationStatus.java` — enum `DIAGNOSING | PROPOSING | AWAITING_REVIEW | COMPLETED | EXPIRED | FAILED`
- [ ] T007 [P] Create `src/main/java/com/example/domain/enums/FailureReason.java` — enum `GUARDRAIL_VIOLATION | TOOL_CALL_ERROR`

### Domain Records (all parallelizable)

- [ ] T008 [P] Create `src/main/java/com/example/domain/AnalyticsSignal.java` — record: `category`, `metricName`, `metricValue`, `receivedAt`
- [ ] T009 [P] Create `src/main/java/com/example/domain/Diagnosis.java` — record: `rootCauses (List<String>)`, `evidenceSummary`
- [ ] T010 [P] Create `src/main/java/com/example/domain/ProposedChange.java` — record: `changeId`, `type (ChangeType)`, `description`, `projectedImpact`, `status (ChangeStatus)`, `rejectionReason`; include `withStatus()` and `withRejectionReason()` builder methods
- [ ] T011 [P] Create `src/main/java/com/example/domain/ReviewDecision.java` — record: `changeId`, `decision (DecisionType)`, `reason`

### Platform Stub Clients (all parallelizable)

- [ ] T012 [P] Create `src/main/java/com/example/application/platform/SearchClient.java` — read: `getSettings(String category) → SearchSettings`; write: `applyRankingChange(String category, String description) → Done`; fixture data per `contracts/platform-tools.md`; `SearchSettings` as inner record with `rankingFactors`, `facets`, `boosts`
- [ ] T013 [P] Create `src/main/java/com/example/application/platform/PromotionsClient.java` — read: `getActivePromotions(String category) → List<Promotion>`; write: `applyPromotionChange(String category, String description) → Done`; fixture data per `contracts/platform-tools.md`; `Promotion` as inner record with negative-performance fixture for `outdoor-grills`
- [ ] T014 [P] Create `src/main/java/com/example/application/platform/RecommendationsClient.java` — read: `getRecommendationRules(String category) → List<RecommendationRule>`; write: `applyRecommendationChange(String category, String description) → Done`; fixture data per `contracts/platform-tools.md`; stale CF rule fixture for `outdoor-grills`
- [ ] T015 [P] Create `src/main/java/com/example/application/platform/AnalyticsClient.java` — read only: `getHistoricalPerformance(String category) → HistoricalMetrics`; fixture data per `contracts/platform-tools.md`; 30-day baseline avg 0.45 for `outdoor-grills`

### Base Configuration

- [ ] T016 Create `src/main/resources/application.conf` — LLM model config (`provider = openai`, `model = "gpt-4o"`); expiry timeout (`com.example.expiry-hours = 48`); consumer disabled at runtime (`akka.javasdk.consumer.signal-topic-consumer.enabled = false`); compile to confirm

**Checkpoint**: Run `mvn compile` — all domain classes and stubs must compile before user story work begins.

---

## Phase 3: User Story 1 — Agent Pipeline (Priority: P1) 🎯 MVP

**Goal**: Submit an analytics signal → DiagnosisAgent calls platform tools to identify root causes → ProposalAgent reads diagnosis from shared session context and proposes corrective changes → recommendation appears in the review tab.

**Independent Test**: Submit `POST /api/signals` with `{category: "outdoor-grills", metricName: "abandonment_rate", metricValue: 0.72}` → verify DiagnosisAgent calls its three lookup tools → verify ProposalAgent produces ≥1 proposed change → verify `GET /api/recommendations` returns the recommendation in `AWAITING_REVIEW` status.

### Implementation for User Story 1

- [ ] T017 [P] [US1] Create `src/main/java/com/example/application/DiagnosisAgent.java` — `@Component(id = "diagnosis-agent")` extends `Agent`; single command `Effect<Diagnosis> diagnose(AnalyticsSignal signal)`; system prompt as defined in plan.md; `@FunctionTool` methods `getSearchSettings(String category)`, `getActivePromotions(String category)`, `getRecommendationRules(String category)` delegating to injected stub clients; `responseConformsTo(Diagnosis.class)`
- [ ] T018 [P] [US1] Create `src/main/java/com/example/application/ProposalAgent.java` — `@Component(id = "proposal-agent")`; inner record `ProposalRequest(String category, String signalSummary)` and `Proposal(List<ProposedChange> changes)`; single command `Effect<Proposal> propose(ProposalRequest request)`; system prompt as defined in plan.md; `@FunctionTool getHistoricalPerformance(String category)` delegating to `AnalyticsClient`; `responseConformsTo(Proposal.class)`; reads DiagnosisAgent output from shared session via `workflowId` session ID
- [ ] T019 [US1] Create `src/main/java/com/example/application/MerchandiserWorkflow.java` — `@Component(id = "merchandiser-workflow")` extends `Workflow<State>`; `State` inner record with all fields from data-model.md; `start(AnalyticsSignal)` command — if terminal/first: reset cycle fields, transition to `diagnosisStep`; if active: store as `pendingSignal`; `diagnosisStep` invokes `DiagnosisAgent::diagnose` with 60 s timeout, `maxRetries(1).failoverTo(failStep)`, transitions to `proposalStep`; `proposalStep` invokes `ProposalAgent::propose` with 60 s timeout, `maxRetries(1).failoverTo(failStep)`, sets status → `AWAITING_REVIEW`, calls `thenPause()`; `failStep` sets `status = FAILED` and `failureReason = TOOL_CALL_ERROR`, calls `thenEnd()`; session ID = `commandContext().workflowId()`; run `mvn compile`
- [ ] T020 [US1] Create `src/main/java/com/example/application/MerchandiserView.java` — `@Component(id = "merchandiser-view")`; inner class `TableUpdater` with `@Consume.FromWorkflow(MerchandiserWorkflow.class)`, `onUpdate(MerchandiserWorkflow.State)` → `effects().updateRow(RecommendationEntry)`; `RecommendationEntry` record per data-model.md (workflowId, category, metricName, metricValue, diagnosisSummary, proposedChanges, status, failureReason, hasPendingSignal, cycleStartedAt); query methods: `getAll()` (ORDER BY cycleStartedAt DESC), `getPending()` (WHERE status = 'AWAITING_REVIEW'), `getById(String id)`; run `mvn compile`
- [ ] T021 [US1] Create `src/main/java/com/example/application/SignalTopicConsumer.java` — `@Component(id = "signal-topic-consumer")` `@Consume.FromTopic("analytics-signals")`; handler derives `workflowId = signal.category() + "-" + signal.metricName()`, calls `componentClient.forWorkflow(workflowId).method(MerchandiserWorkflow::start).invoke(signal)`; returns `effects().done()`; disabled at runtime via `application.conf`
- [ ] T022 [US1] Create `src/main/java/com/example/api/MerchandiserEndpoint.java` — `@HttpEndpoint` (no root path), `@Acl(allow = @Acl.Matcher(principal = Acl.Principal.ALL))`; API inner records: `SignalRequest`, `SignalResponse`, `RecommendationListResponse`, `RecommendationResponse`; handlers: `POST /api/signals` → derives workflowId, calls `MerchandiserWorkflow::start`, returns `201 SignalResponse(workflowId)`; `GET /api/recommendations` → queries `MerchandiserView::getAll`, returns `200 RecommendationListResponse`; `GET /api/recommendations/{id}` → queries `MerchandiserView::getById`, returns `200` or `404`; `GET /` → serves `index.html` from classpath; run `mvn compile`
- [ ] T023 [US1] Create `src/main/resources/static/index.html` — two-tab layout: **Signal tab** with form fields `category`, `metricName`, `metricValue` and submit button calling `POST /api/signals`; **Review tab** with recommendations list fetched from `GET /api/recommendations` showing status, diagnosisSummary, and proposedChanges for each entry; plain HTML/CSS/JS — no frameworks

### Tests for User Story 1

- [ ] T024 [P] [US1] Create `src/test/java/com/example/application/DiagnosisAgentTest.java` — extends `TestKitSupport`; registers `TestModelProvider` for `DiagnosisAgent`; test: invoke `diagnose()` with outdoor-grills signal, mock model response with valid `Diagnosis` JSON, assert `rootCauses` non-empty and `evidenceSummary` present; test: verify that @FunctionTool methods are callable (invoke with mock that inspects tool call context)
- [ ] T025 [P] [US1] Create `src/test/java/com/example/application/ProposalAgentTest.java` — extends `TestKitSupport`; registers `TestModelProvider` for `ProposalAgent`; test: invoke `propose()` with a `ProposalRequest`, mock model response with valid `Proposal` JSON, assert at least one `ProposedChange` with all required fields; use same `sessionId` as a prior `DiagnosisAgent` invocation to verify session context is shared
- [ ] T026 [US1] Create `src/test/java/com/example/application/MerchandiserWorkflowTest.java` — extends `TestKitSupport`; registers `TestModelProvider` for both agents; test: `start()` with outdoor-grills signal → mock diagnosis and proposal responses → assert workflow reaches `AWAITING_REVIEW` → assert `proposedChanges` non-empty; test: second `start()` while DIAGNOSING → assert `pendingSignal` stored and not immediately processed
- [ ] T027 [US1] Create `src/test/java/com/example/api/MerchandiserEndpointIntegrationTest.java` — extends `TestKitSupport`; test: `POST /api/signals` returns `201` with `recommendationId`; test: `GET /api/recommendations` returns non-empty list after signal; test (SC-002): publish signal to mocked `analytics-signals` topic via `TestKit` topic support and confirm same pipeline is triggered as POST path; use `Awaitility` for async assertions

**Checkpoint**: `mvn verify` — all Phase 3 tests pass; `POST /api/signals` + `GET /api/recommendations` work end-to-end.

---

## Phase 4: User Story 2 — Merchandiser Review & Approve/Reject (Priority: P1)

**Goal**: Merchandiser opens the review tab, sees pending recommendations, approves or rejects each proposed change. Approved changes are published to the platform services. Recommendations expire automatically if unreviewed. Review tab updates in real time via SSE.

**Independent Test**: Pre-load one pending recommendation with two proposed changes → approve the first, reject the second → verify only the first is published to the platform stub → verify decision record contains both outcomes → verify SSE stream delivers the COMPLETED update.

### Implementation for User Story 2

- [ ] T028 [US2] Extend `src/main/java/com/example/application/MerchandiserWorkflow.java` — add `submitDecision(List<ReviewDecision>)` command: validates status is `AWAITING_REVIEW`, applies decisions to `proposedChanges`, sets status → `COMPLETED`, calls `thenEnd()`; if `pendingSignal` present, immediately resets cycle and transitions to `diagnosisStep`; add `expire()` command: validates status is `AWAITING_REVIEW`, sets status → `EXPIRED`, calls `thenEnd()`; if `pendingSignal` present, starts next cycle; add expiry timer scheduling to `start()` command using `TimerScheduler.createSingleTimer` keyed on `workflowId`, reading delay from `com.example.expiry-hours` config
- [ ] T029 [US2] Create `src/main/java/com/example/application/ApprovedChangesConsumer.java` — `@Component(id = "approved-changes-consumer")` `@Consume.FromWorkflow(MerchandiserWorkflow.class)`; `onUpdate(MerchandiserWorkflow.State state)`: ignores all states except `COMPLETED`; for each `ProposedChange` where `status == APPROVED`, routes by `change.type()` to `SearchService::applyRankingChange`, `PromotionsService::applyPromotionChange`, or `RecommendationsService::applyRecommendationChange`; logs each call; returns `effects().done()`
- [ ] T030 [US2] Extend `src/main/java/com/example/api/MerchandiserEndpoint.java` — add `DecisionsRequest` and `DecisionItem` inner records; add `POST /api/recommendations/{id}/decisions` → validates recommendation in `AWAITING_REVIEW`, calls `MerchandiserWorkflow::submitDecision`, returns `200` or `400`; add `GET /api/recommendations/events` SSE handler → opens `EventStream` from `MerchandiserView::getAll`, serialises each `RecommendationEntry` as SSE `data:` event; declare `/api/recommendations/events` path before `{id}` path in class to avoid route shadowing
- [ ] T031 [US2] Update `src/main/resources/static/index.html` — **Review tab**: add approve/reject buttons per proposed change; wire `POST /api/recommendations/{id}/decisions`; add SSE client (`EventSource`) subscribing to `/api/recommendations/events`, updating the review list in real time without page refresh; show `failureReason` label when status is `FAILED`

### Tests for User Story 2

- [ ] T032 [P] [US2] Extend `src/test/java/com/example/application/MerchandiserWorkflowTest.java` — add tests: `submitDecision()` with mix of APPROVED/REJECTED decisions → assert `proposedChanges` statuses correct and status → `COMPLETED`; `expire()` → assert status → `EXPIRED`; `submitDecision()` with `pendingSignal` present → assert next cycle starts immediately; `start()` replaces previously queued `pendingSignal` with newer signal
- [ ] T033 [US2] Extend `src/test/java/com/example/api/MerchandiserEndpointIntegrationTest.java` — add tests: `POST /api/recommendations/{id}/decisions` with APPROVED + REJECTED mix → assert `200`; assert APPROVED change triggers stub call and REJECTED does not; test `400` when recommendation not in `AWAITING_REVIEW`; test SSE endpoint returns `text/event-stream` content type

**Checkpoint**: `mvn verify` — full HITL loop demonstrable; SC-004 (no change published without recorded approval) verified.

---

## Phase 5: User Story 3 — Guardrails Screen Agent Responses (Priority: P2)

**Goal**: `PromotionSafetyGuard` intercepts unsafe proposals before they are persisted. Blocked recommendations appear as `FAILED` with `GUARDRAIL_VIOLATION` reason in the review tab — no policy details exposed.

**Independent Test**: Mock `ProposalAgent` to return a proposal containing a >30% discount → verify the recommendation appears in the review tab as `FAILED` with `failureReason = GUARDRAIL_VIOLATION` and no discount > 30% in `proposedChanges`.

### Implementation for User Story 3

- [ ] T034 [US3] Create `src/main/java/com/example/application/guardrails/PromotionSafetyGuard.java` — implements `TextGuardrail`; inspects model response text for numeric discount percentages > 30; also checks for promotions applied to any category in a configurable excluded-categories list (read from config); throws `GuardrailException("Discount ceiling exceeded")` on violation; no constructor injection — managed by Akka runtime
- [ ] T035 [US3] Extend `src/main/resources/application.conf` — add guardrail config block: `akka.javasdk.agent.guardrails."promotion-safety" { class = "com.example.application.guardrails.PromotionSafetyGuard", agents = ["*"], category = CUSTOM, use-for = ["model-response"], report-only = false }`
- [ ] T036 [US3] Extend `src/main/java/com/example/application/MerchandiserWorkflow.java` — update `failStep` to distinguish `GuardrailException` (sets `failureReason = GUARDRAIL_VIOLATION`) from other failures (`TOOL_CALL_ERROR`); expose failure reason via workflow state so `MerchandiserView` projects it correctly

### Tests for User Story 3

- [ ] T037 [P] [US3] Extend `src/test/java/com/example/application/ProposalAgentTest.java` — add test: configure `TestModelProvider` to return a proposal with 40% discount → invoke `propose()` → assert `GuardrailException` is thrown (or caught and surfaced as FAILED) and no 40% discount appears in any returned change; add test: valid proposal within 30% ceiling passes through unchanged

**Checkpoint**: `mvn verify` — guardrail violation produces `FAILED` recommendation with correct `failureReason`; SC-006 full demo flow passes end-to-end.

---

## Phase N: Polish & Cross-Cutting Concerns

- [ ] T038 [P] Update `README.md` — replace skeleton content with service name, build/run instructions, and curl examples for `POST /api/signals`, `GET /api/recommendations`, and `POST /api/recommendations/{id}/decisions`
- [ ] T039 Run `mvn verify` clean pass; run `akka_local_run_service` and smoke-test full demo flow: submit outdoor-grills signal → confirm recommendation appears in review tab → approve changes → confirm platform stub calls logged

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — start immediately
- **Phase 2 (Foundational)**: Depends on Phase 1 — **BLOCKS all user stories**
- **Phase 3 (US1)**: Depends on Phase 2
- **Phase 4 (US2)**: Depends on Phase 3 (extends workflow + endpoint)
- **Phase 5 (US3)**: Depends on Phase 3 (adds guardrail to existing agents)
- **Polish**: Depends on Phase 3 + 4 + 5

### User Story Dependencies

- **US1 (P1)**: Start after Phase 2 — no dependencies on US2 or US3
- **US2 (P1)**: Start after US1 complete — extends workflow and endpoint files
- **US3 (P2)**: Can start in parallel with US2 after US1 — only adds new files + config + one workflow extension

### Within Each User Story

- Domain-only tasks (T003–T011) are fully parallelizable
- Platform stubs (T012–T015) are fully parallelizable
- Within US1: DiagnosisAgent (T017) and ProposalAgent (T018) are parallel; Workflow (T019) depends on both agents; View (T020) depends on Workflow; Endpoint (T022) depends on View
- Within US2: `submitDecision`/`expire` workflow extensions (T028) are independent of `ApprovedChangesConsumer` (T029); SSE endpoint (T030) depends on View being established
- US3 PromotionSafetyGuard (T034) and config (T035) are parallel; workflow extension (T036) depends on both

---

## Parallel Execution Examples

### Phase 2 Parallels

```
# Launch all at once — each touches a separate file:
Task T003: ChangeType enum
Task T004: ChangeStatus enum
Task T005: DecisionType enum
Task T006: RecommendationStatus enum
Task T007: FailureReason enum
Task T008: AnalyticsSignal record
Task T009: Diagnosis record
Task T010: ProposedChange record
Task T011: ReviewDecision record
Task T012: SearchClient
Task T013: PromotionsClient
Task T014: RecommendationsClient
Task T015: AnalyticsClient
```

### Phase 3 Parallels

```
# Agents can be written in parallel:
Task T017: DiagnosisAgent.java
Task T018: ProposalAgent.java

# Agent tests can run in parallel after agents are implemented:
Task T024: DiagnosisAgentTest.java
Task T025: ProposalAgentTest.java
```

### Phase 5 Parallels

```
# Guardrail and config are independent:
Task T034: PromotionSafetyGuard.java
Task T035: application.conf guardrail block
```

---

## Implementation Strategy

### MVP First (User Story 1 Only — ~Phase 1–3)

1. Complete Phase 1: Setup
2. Complete Phase 2: Foundational domain + stubs + config
3. Complete Phase 3: US1 agent pipeline
4. **STOP and VALIDATE**: `mvn verify`; smoke-test `POST /api/signals` → `GET /api/recommendations`
5. Demo-ready for pipeline + view (no HITL interaction yet)

### Incremental Delivery

1. Phase 1–3 complete → MVP demo: signal in, diagnosis + proposal pipeline, review tab shows AWAITING_REVIEW
2. Add Phase 4 (US2) → Full HITL demo: approve/reject, changes published, SSE updates
3. Add Phase 5 (US3) → Guardrail demo: unsafe proposal blocked, FAILED in review tab
4. Polish → Production-quality README, clean test run, local smoke test

### Parallel Team Strategy (2 developers after Phase 2)

- **Developer A**: Phase 3 (US1) → Phase 4 (US2 HITL + expiry)
- **Developer B**: Phase 5 (US3 guardrails) — can start independently after T019 (Workflow) is in place

---

## Notes

- T019 (MerchandiserWorkflow) is the single most complex task — read `akka-context/sdk/workflows.html.md` and `akka-context/sdk/agents/orchestrating.html.md` before starting
- T017/T018 (Agents): read `akka-context/sdk/agents.html.md` and `akka-context/sdk/agents/extending.html.md` for `@FunctionTool` patterns
- T034 (PromotionSafetyGuard): read `akka-context/sdk/agents/guardrails.html.md` before starting
- Session ID = `commandContext().workflowId()` — this is what makes ProposalAgent read the Diagnosis from shared session memory without any explicit passing of data
- `SignalTopicConsumer` (T021) is disabled at runtime; it exists only to be exercised in T027 via Akka TestKit topic support
- `thenPause()` in `proposalStep` (T019) is what enables the HITL wait — the workflow persists its state and halts until `submitDecision()` is called
- Never inject `ComponentClient` into entities or views — it belongs only in Workflows, Consumers, Endpoints, Agents, and TimedActions