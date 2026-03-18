package com.example.application;

import akka.javasdk.agent.Agent;
import akka.javasdk.annotations.Component;
import com.example.application.platform.PromotionsService;
import com.example.application.platform.RecommendationsService;
import com.example.application.platform.SearchService;
import com.example.domain.AnalyticsSignal;
import com.example.domain.Diagnosis;

/**
 * Diagnosis specialist agent.
 * Retrieves current category data via @FunctionTool interfaces
 * and identifies root causes for observed metric anomalies.
 * Session is shared with ProposalAgent via the workflow ID.
 */
@Component(id = "diagnosis-agent")
public class DiagnosisAgent extends Agent {

    private static final String SYSTEM_MESSAGE = """
            You are a merchandising diagnosis specialist. Analyze the provided analytics signal
            for the given product category. Use your tools to retrieve current search settings,
            active promotions, and recommendation rules. Identify 1-3 specific root causes for
            the observed metric anomaly, supported by evidence from the tool results.
            Return a concise, factual diagnosis — do not speculate beyond what the data shows.
            """.stripIndent();

    private final SearchService searchService;
    private final PromotionsService promotionsService;
    private final RecommendationsService recommendationsService;

    public DiagnosisAgent(
            SearchService searchService,
            PromotionsService promotionsService,
            RecommendationsService recommendationsService) {
        this.searchService = searchService;
        this.promotionsService = promotionsService;
        this.recommendationsService = recommendationsService;
    }

    public Effect<Diagnosis> diagnose(AnalyticsSignal signal) {
        String userMessage = """
                Analyze the following analytics signal and identify root causes.
                Category: %s
                Metric: %s = %.2f
                Use your tools to retrieve current settings, promotions, and recommendation rules
                for this category.
                """.formatted(signal.category(), signal.metricName(), signal.metricValue());

        return effects()
                .systemMessage(SYSTEM_MESSAGE)
                .tools(searchService, promotionsService, recommendationsService)
                .userMessage(userMessage)
                .responseConformsTo(Diagnosis.class)
                .thenReply();
    }
}