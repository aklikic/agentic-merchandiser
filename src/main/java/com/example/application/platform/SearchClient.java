package com.example.application.platform;

import akka.Done;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stub implementation of SearchService.
 * Returns hardcoded fixture data keyed by category.
 */
public class SearchClient implements SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchClient.class);

    @Override
    public SearchSettings getSettings(String category) {
        return switch (category) {
            case "outdoor-grills" -> new SearchSettings(
                "outdoor-grills",
                List.of(
                    new RankingFactor("relevance", 0.5),
                    new RankingFactor("popularity", 0.3),
                    new RankingFactor("price", 0.2)
                ),
                List.of(
                    new Facet("brand", true, 0),
                    new Facet("fuel_type", true, 0),
                    new Facet("grill_size", false, 0)  // disabled — detectable root cause
                ),
                List.of(new Boost("inStock", "true", 1.5))
            );
            case "patio-furniture" -> new SearchSettings(
                "patio-furniture",
                List.of(
                    new RankingFactor("relevance", 0.2),  // low relevance weight — detectable root cause
                    new RankingFactor("popularity", 0.5),
                    new RankingFactor("price", 0.3)
                ),
                List.of(
                    new Facet("material", true, 0),
                    new Facet("color", true, 0),
                    new Facet("size", true, 0)
                ),
                List.of(new Boost("inStock", "true", 1.5))
            );
            default -> new SearchSettings(
                category,
                List.of(
                    new RankingFactor("relevance", 0.5),
                    new RankingFactor("popularity", 0.3),
                    new RankingFactor("price", 0.2)
                ),
                List.of(new Facet("brand", true, 0)),
                List.of(new Boost("inStock", "true", 1.5))
            );
        };
    }

    @Override
    public Done applyRankingChange(String category, String description) {
        log.info("[STUB] Applying ranking change for category '{}': {}", category, description);
        return Done.getInstance();
    }
}