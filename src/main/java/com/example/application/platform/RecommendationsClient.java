package com.example.application.platform;

import akka.Done;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stub implementation of RecommendationsService.
 * Returns hardcoded fixture data keyed by category.
 */
public class RecommendationsClient implements RecommendationsService {

    private static final Logger log = LoggerFactory.getLogger(RecommendationsClient.class);

    @Override
    public List<RecommendationRule> getRecommendationRules(String category) {
        return switch (category) {
            case "outdoor-grills" -> List.of(
                new RecommendationRule("rule-001", "Trending products", "trending", 0.8, "2026-01-15"),
                new RecommendationRule(
                    "rule-002",
                    "Collaborative filtering",
                    "collaborative_filtering",
                    0.2,         // low weight — detectable root cause
                    "2025-11-01" // stale — detectable root cause
                )
            );
            case "patio-furniture" -> List.of(
                new RecommendationRule("rule-003", "Trending products", "trending", 0.9, "2026-02-01"),
                new RecommendationRule("rule-004", "Collaborative filtering", "collaborative_filtering", 0.1, "2025-06-01")
            );
            default -> List.of(
                new RecommendationRule("rule-default-001", "Trending products", "trending", 0.6, "2026-01-01"),
                new RecommendationRule("rule-default-002", "Collaborative filtering", "collaborative_filtering", 0.4, "2026-01-01")
            );
        };
    }

    @Override
    public Done applyRecommendationChange(String category, String description) {
        log.info("[STUB] Applying recommendation change for category '{}': {}", category, description);
        return Done.getInstance();
    }
}