package com.example.application.platform;

import akka.javasdk.annotations.Description;
import akka.javasdk.annotations.FunctionTool;

/**
 * Analytics service contract (read-only).
 * Methods are annotated with @FunctionTool so agents can call them.
 */
public interface AnalyticsService {

    record HistoricalMetrics(
        String category,
        int periodDays,
        double avgAbandonmentRate,
        double avgClickThrough,
        double avgConversion,
        double avgOrderValue,
        String peakConversionPeriod) {}

    @FunctionTool(description = "Returns 30-day historical baseline performance metrics for a product category, including average abandonment rate, click-through, conversion, and order value. Use this to quantify how far current metrics deviate from the baseline when estimating projected impact.")
    HistoricalMetrics getHistoricalPerformance(
        @Description("The product category identifier, e.g. 'outdoor-grills'") String category);
}