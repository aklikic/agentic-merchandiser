package com.example.application.platform;

import akka.Done;
import akka.javasdk.annotations.Description;
import akka.javasdk.annotations.FunctionTool;
import java.util.List;

/**
 * Recommendations service contract.
 * Read methods are annotated with @FunctionTool so agents can call them.
 * Write methods are called directly by ApprovedChangesConsumer.
 */
public interface RecommendationsService {

    record RecommendationRule(
        String ruleId,
        String name,
        String strategy,
        double weight,
        String lastUpdated) {}

    @FunctionTool(description = "Returns active recommendation strategy rules for a product category, including strategy weights and last-updated dates. Use this to identify stale or low-weight recommendation rules contributing to poor product discovery.")
    List<RecommendationRule> getRecommendationRules(
        @Description("The product category identifier, e.g. 'outdoor-grills'") String category);

    Done applyRecommendationChange(String category, String description);
}