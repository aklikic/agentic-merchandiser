# HTTP API Contract: Agentic Merchandiser

Base URL: `http://localhost:8080`

---

## POST /api/signals

Submit an analytics signal to trigger the agent pipeline. Accepted from both the demo UI and as the equivalent of the upstream topic message.

**Request**
```json
POST /api/signals
Content-Type: application/json

{
  "category": "outdoor-grills",
  "metricName": "abandonment_rate",
  "metricValue": 0.72
}
```

**Response — 201 Created**
```json
{
  "recommendationId": "outdoor-grills-1710678400000"
}
```

**Response — 400 Bad Request** (missing or invalid fields)
```json
{
  "error": "category must not be blank"
}
```

---

## GET /api/recommendations

List all recommendations. The review tab uses this to populate the queue. Results ordered by `createdAt` descending.

**Request**
```
GET /api/recommendations
```

**Response — 200 OK**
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
        },
        {
          "changeId": "d2e3f4a5-b6c7-8901-bcde-f12345678901",
          "type": "PROMOTION",
          "description": "Increase discount on Weber compact grills from 10% to 20% through Memorial Day",
          "projectedImpact": "Estimated +8% conversion based on prior seasonal campaigns",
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

**Response — 200 OK** (empty)
```json
{
  "entries": []
}
```

---

## GET /api/recommendations/{id}

Get a single recommendation by ID.

**Request**
```
GET /api/recommendations/outdoor-grills-1710678400000
```

**Response — 200 OK**
```json
{
  "entry": {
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
}
```

**Response — 404 Not Found**
```json
{
  "error": "Recommendation not found: outdoor-grills-1710678400000"
}
```

---

## POST /api/recommendations/{id}/decisions

Submit approve or reject decisions for proposed changes. Partial decisions are allowed — approve one, reject another in the same call. This resumes the paused workflow.

**Request**
```json
POST /api/recommendations/outdoor-grills-1710678400000/decisions
Content-Type: application/json

{
  "decisions": [
    {
      "changeId": "c1a2b3c4-d5e6-7890-abcd-ef1234567890",
      "decision": "APPROVED",
      "reason": null
    },
    {
      "changeId": "d2e3f4a5-b6c7-8901-bcde-f12345678901",
      "decision": "REJECTED",
      "reason": "Budget freeze until Q2"
    }
  ]
}
```

**Response — 200 OK**
```json
{}
```

**Response — 400 Bad Request** (unknown changeId, or recommendation not in AWAITING_REVIEW)
```json
{
  "error": "Recommendation is not awaiting review"
}
```

**Response — 404 Not Found**
```json
{
  "error": "Recommendation not found: outdoor-grills-1710678400000"
}
```

---

## GET /

Serves the two-tab demo UI as static HTML.

**Response — 200 OK**
```
Content-Type: text/html
[HTML page with Signal Submission tab and Review Queue tab]
```