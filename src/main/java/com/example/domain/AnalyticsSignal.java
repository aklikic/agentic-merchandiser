package com.example.domain;

import java.time.Instant;

public record AnalyticsSignal(
    String category,
    String metricName,
    double metricValue,
    Instant receivedAt) {

    public AnalyticsSignal(String category, String metricName, double metricValue) {
        this(category, metricName, metricValue, Instant.now());
    }
}