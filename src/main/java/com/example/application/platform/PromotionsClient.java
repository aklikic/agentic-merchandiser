package com.example.application.platform;

import akka.Done;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stub implementation of PromotionsService.
 * Returns hardcoded fixture data keyed by category.
 */
public class PromotionsClient implements PromotionsService {

    private static final Logger log = LoggerFactory.getLogger(PromotionsClient.class);

    @Override
    public List<Promotion> getActivePromotions(String category) {
        return switch (category) {
            case "outdoor-grills" -> List.of(
                new Promotion(
                    "promo-001",
                    "Spring Grill Sale",
                    10.0,
                    List.of("outdoor-grills"),
                    "2026-03-01",
                    "2026-05-31",
                    -0.08,   // underperforming vs baseline — detectable root cause
                    -0.12    // underperforming vs baseline — detectable root cause
                )
            );
            case "patio-furniture" -> List.of();  // no active promotions — detectable root cause
            default -> List.of();
        };
    }

    @Override
    public Done applyPromotionChange(String category, String description) {
        log.info("[STUB] Applying promotion change for category '{}': {}", category, description);
        return Done.getInstance();
    }
}