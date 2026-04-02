# Diagrams: Agentic Merchandiser

**Feature**: `001-agentic-merchandiser` | **Source**: [`plan.md`](plan.md)

---

## 1. Component Dependencies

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
    style ANALYTICS_UP   stroke-dasharray:5 5,stroke:#999,fill:#f5f5f5,color:#333
    style PLATFORM_STUBS stroke-dasharray:5 5,stroke:#999,fill:#f5f5f5,color:#333

    %% Topic node styling
    style SIGNALS_TOPIC  fill:#FFF9C4,stroke:#F9A825,color:#333
```

---

## 2. Sequence Diagram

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

## 3. Workflow State Machine

### 3.1 MerchandiserWorkflow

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