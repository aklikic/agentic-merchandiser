package com.example.application.platform;

import akka.Done;
import akka.javasdk.annotations.Description;
import akka.javasdk.annotations.FunctionTool;
import java.util.List;

/**
 * Search ranking service contract.
 * Read methods are annotated with @FunctionTool so agents can call them.
 * Write methods are called directly by ApprovedChangesConsumer.
 */
public interface SearchService {

    record RankingFactor(String name, double weight) {}
    record Facet(String name, boolean enabled, int activeFilterCount) {}
    record Boost(String field, String value, double factor) {}
    record SearchSettings(
        String category,
        List<RankingFactor> rankingFactors,
        List<Facet> facets,
        List<Boost> boosts) {}

    @FunctionTool(description = "Returns current search ranking configuration for a product category, including ranking factors, active facets, and boosts. Use this to identify misconfigured facets or poor ranking weights contributing to low search engagement.")
    SearchSettings getSettings(
        @Description("The product category identifier, e.g. 'outdoor-grills'") String category);

    Done applyRankingChange(String category, String description);
}