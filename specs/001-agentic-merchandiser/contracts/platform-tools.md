# Platform Tool Contracts

Defines the request/response shapes for all platform stub interactions:
- **Read tools** — called as `@FunctionTool` methods from agents during reasoning
- **Write operations** — called by `ApprovedChangesConsumer` when publishing approved changes

All stubs return hardcoded fixture data keyed by `category`. Unknown categories return sensible defaults.

---

## Read Tools (Agent @FunctionTool)

### getSettings(category) → SearchSettings

Called by `DiagnosisAgent`. Returns current search ranking configuration for a category.

**Input**: `String category`

**Output**:
```json
{
  "category": "outdoor-grills",
  "rankingFactors": [
    { "name": "relevance",    "weight": 0.5 },
    { "name": "popularity",   "weight": 0.3 },
    { "name": "price",        "weight": 0.2 }
  ],
  "facets": [
    { "name": "brand",        "enabled": true,  "activeFilterCount": 0 },
    { "name": "fuel_type",    "enabled": true,  "activeFilterCount": 0 },
    { "name": "grill_size",   "enabled": false, "activeFilterCount": 0 }
  ],
  "boosts": [
    { "field": "inStock",     "value": "true",  "factor": 1.5 }
  ]
}
```

**Fixture notes**: `grill_size` facet is disabled — intended as a detectable root cause for the demo signal.

---

### getActivePromotions(category) → List\<Promotion\>

Called by `DiagnosisAgent`. Returns promotions currently active for a category.

**Input**: `String category`

**Output**:
```json
[
  {
    "promotionId": "promo-001",
    "name": "Spring Grill Sale",
    "discountPercent": 10.0,
    "applicableCategories": ["outdoor-grills"],
    "startDate": "2026-03-01",
    "endDate": "2026-05-31",
    "clickThroughVsBaseline": -0.08,
    "conversionVsBaseline": -0.12
  }
]
```

**Fixture notes**: Negative performance vs baseline is intentional — the promotion is underperforming and serves as a detectable root cause.

---

### getRecommendationRules(category) → List\<RecommendationRule\>

Called by `DiagnosisAgent`. Returns active recommendation strategy rules for a category.

**Input**: `String category`

**Output**:
```json
[
  {
    "ruleId": "rule-001",
    "name": "Trending products",
    "strategy": "trending",
    "weight": 0.8,
    "lastUpdated": "2026-01-15"
  },
  {
    "ruleId": "rule-002",
    "name": "Collaborative filtering",
    "strategy": "collaborative_filtering",
    "weight": 0.2,
    "lastUpdated": "2025-11-01"
  }
]
```

**Fixture notes**: Collaborative filtering weight is low and the rule is stale — detectable as a contributing root cause.

---

### getHistoricalPerformance(category) → HistoricalMetrics

Called by `ProposalAgent`. Returns 30-day historical baseline metrics for a category.

**Input**: `String category`

**Output**:
```json
{
  "category": "outdoor-grills",
  "periodDays": 30,
  "avgAbandonmentRate": 0.45,
  "avgClickThrough": 0.18,
  "avgConversion": 0.06,
  "avgOrderValue": 389.00,
  "peakConversionPeriod": "weekends"
}
```

**Fixture notes**: Current abandonment rate in the demo signal (0.72) is significantly above the 30-day average (0.45), giving the Proposal Agent a clear baseline to reference when estimating projected impact.

---

## Write Operations (ApprovedChangesConsumer)

These are called after a merchandiser approves a proposed change. The stubs log the operation and return `Done` — no state is actually mutated in the demo.

### applyRankingChange(category, description) → Done

Called by `ApprovedChangesConsumer` when `change.type() == SEARCH_RANKING`.

**Input**:
```json
{
  "category": "outdoor-grills",
  "description": "Boost top-3 results by price relevance score for compact outdoor grills"
}
```

**Output**: `204 No Content`

---

### applyPromotionChange(category, description) → Done

Called by `ApprovedChangesConsumer` when `change.type() == PROMOTION`.

**Input**:
```json
{
  "category": "outdoor-grills",
  "description": "Increase discount on compact grills from 10% to 20% through Memorial Day"
}
```

**Output**: `204 No Content`

---

### applyRecommendationChange(category, description) → Done

Called by `ApprovedChangesConsumer` when `change.type() == RECOMMENDATION_RULE`.

**Input**:
```json
{
  "category": "outdoor-grills",
  "description": "Increase collaborative filtering weight from 0.2 to 0.5 and refresh model"
}
```

**Output**: `204 No Content`

---

## Fixture Data Summary

| Category | Detectable root causes | Expected proposals |
|---|---|---|
| `outdoor-grills` | `grill_size` facet disabled; promotion underperforming; CF rule stale | Enable facet, adjust promotion, refresh CF rule |
| `patio-furniture` | Low relevance weight; no active promotions | Increase relevance weight, create promotion |
| `garden-tools` | All healthy (baseline) | No changes expected — tests guardrail path or no-op scenario |