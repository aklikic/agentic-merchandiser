package com.example.application;

import akka.javasdk.JsonSupport;
import akka.javasdk.testkit.TestKit;
import akka.javasdk.testkit.TestKitSupport;
import akka.javasdk.testkit.TestModelProvider;
import com.example.domain.AnalyticsSignal;
import com.example.domain.Diagnosis;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class DiagnosisAgentTest extends TestKitSupport {

    private final TestModelProvider diagnosisModel = new TestModelProvider();

    @Override
    protected TestKit.Settings testKitSettings() {
        return TestKit.Settings.DEFAULT
                .withAdditionalConfig("akka.javasdk.agent.openai.api-key = n/a")
                .withModelProvider(DiagnosisAgent.class, diagnosisModel);
    }

    @Test
    public void testDiagnoseReturnsStructuredDiagnosis() {
        var expectedDiagnosis = new Diagnosis(
                List.of(
                        "Collaborative filtering rule has low weight (0.2) and stale model (2025-11-01)",
                        "Active promotion is underperforming vs baseline (-8% CTR, -12% conversion)"
                ),
                "Search settings, promotion, and recommendation data retrieved for outdoor-grills."
        );
        diagnosisModel.fixedResponse(JsonSupport.encodeToString(expectedDiagnosis));

        var signal = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);
        var sessionId = UUID.randomUUID().toString();

        var result = componentClient
                .forAgent()
                .inSession(sessionId)
                .method(DiagnosisAgent::diagnose)
                .invoke(signal);

        assertThat(result.rootCauses()).hasSize(2);
        assertThat(result.rootCauses().get(0)).contains("Collaborative filtering");
        assertThat(result.evidenceSummary()).isNotBlank();
    }

    @Test
    public void testDiagnoseWithUnknownCategoryReturnsDefaultDiagnosis() {
        var expectedDiagnosis = new Diagnosis(
                List.of("No obvious anomalies found in current settings"),
                "Default settings retrieved for unknown-category."
        );
        diagnosisModel.fixedResponse(JsonSupport.encodeToString(expectedDiagnosis));

        var signal = new AnalyticsSignal("unknown-category", "cart_abandonment_rate", 0.50);
        var sessionId = UUID.randomUUID().toString();

        var result = componentClient
                .forAgent()
                .inSession(sessionId)
                .method(DiagnosisAgent::diagnose)
                .invoke(signal);

        assertThat(result.rootCauses()).isNotEmpty();
        assertThat(result.evidenceSummary()).isNotBlank();
    }
}