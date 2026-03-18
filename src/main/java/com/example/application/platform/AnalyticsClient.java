package com.example.application.platform;

/**
 * Stub implementation of AnalyticsService (read-only).
 * Returns hardcoded 30-day historical baseline metrics keyed by category.
 */
public class AnalyticsClient implements AnalyticsService {

    @Override
    public HistoricalMetrics getHistoricalPerformance(String category) {
        return switch (category) {
            case "outdoor-grills" -> new HistoricalMetrics(
                "outdoor-grills",
                30,
                0.45,   // current signal (0.72) is significantly above this baseline
                0.18,
                0.06,
                389.00,
                "weekends"
            );
            case "patio-furniture" -> new HistoricalMetrics(
                "patio-furniture",
                30,
                0.38,
                0.22,
                0.08,
                520.00,
                "weekends"
            );
            default -> new HistoricalMetrics(
                category,
                30,
                0.40,
                0.20,
                0.07,
                250.00,
                "weekdays"
            );
        };
    }
}