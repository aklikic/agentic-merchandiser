package com.example.api;

import akka.javasdk.JsonSupport;
import akka.javasdk.testkit.TestKit;
import akka.javasdk.testkit.TestKitSupport;
import akka.javasdk.testkit.TestModelProvider;
import com.example.application.DiagnosisAgent;
import com.example.application.MerchandiserView;
import com.example.application.MerchandiserWorkflow;
import com.example.application.ProposalAgent;
import com.example.domain.AnalyticsSignal;
import com.example.domain.Diagnosis;
import com.example.domain.ReviewDecision;
import com.example.domain.enums.ChangeStatus;
import com.example.domain.enums.DecisionType;
import com.example.domain.enums.RecommendationStatus;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

import java.util.List;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for MerchandiserEndpoint.
 * Uses httpClient (not componentClient) to test the REST API end-to-end.
 */
public class MerchandiserEndpointIntegrationTest extends TestKitSupport {

    private final TestModelProvider diagnosisModel = new TestModelProvider();
    private final TestModelProvider proposalModel = new TestModelProvider();

    @Override
    protected TestKit.Settings testKitSettings() {
        return TestKit.Settings.DEFAULT
                .withAdditionalConfig("akka.javasdk.agent.openai.api-key = n/a")
                .withModelProvider(DiagnosisAgent.class, diagnosisModel)
                .withModelProvider(ProposalAgent.class, proposalModel);
    }

    private void setupMocks() {
        diagnosisModel.fixedResponse(JsonSupport.encodeToString(new Diagnosis(
                List.of("CF rule weight too low", "Promotion underperforming"),
                "Evidence retrieved for outdoor-grills."
        )));
        proposalModel.fixedResponse(JsonSupport.encodeToString(new ProposalAgent.Proposal(List.of(
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "RECOMMENDATION_RULE", "Increase CF weight to 0.5", "estimated +12% CTR"),
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "SEARCH_RANKING", "Enable grill_size facet", "estimated +8% conversion")
        ))));
    }

    @Test
    public void testSubmitSignalReturnsWorkflowId() {
        setupMocks();

        var signal = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);

        var response = httpClient
                .POST("/api/signals")
                .withRequestBody(signal)
                .responseBodyAs(MerchandiserEndpoint.SignalResponse.class)
                .invoke();

        assertThat(response.status().isSuccess()).isTrue();
        assertThat(response.body().workflowId()).isEqualTo("outdoor-grills-cart_abandonment_rate");
    }

    @Test
    public void testGetAllRecommendationsReturnsEmptyInitially() {
        var response = httpClient
                .GET("/api/recommendations")
                .responseBodyAs(MerchandiserView.RecommendationEntries.class)
                .invoke();

        assertThat(response.status().isSuccess()).isTrue();
        assertThat(response.body().entries()).isNotNull();
    }

    @Test
    public void testSubmitSignalAndRetrieveRecommendation() {
        setupMocks();

        var signal = new AnalyticsSignal("patio-furniture", "cart_abandonment_rate", 0.55);

        var signalResponse = httpClient
                .POST("/api/signals")
                .withRequestBody(signal)
                .responseBodyAs(MerchandiserEndpoint.SignalResponse.class)
                .invoke();

        assertThat(signalResponse.status().isSuccess()).isTrue();
        var workflowId = signalResponse.body().workflowId();
        assertThat(workflowId).isEqualTo("patio-furniture-cart_abandonment_rate");

        // Wait until view has the row at AWAITING_REVIEW
        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var recResponse = httpClient
                            .GET("/api/recommendations/" + workflowId)
                            .responseBodyAs(MerchandiserView.RecommendationEntry.class)
                            .invoke();

                    assertThat(recResponse.status().isSuccess()).isTrue();
                    assertThat(recResponse.body().category()).isEqualTo("patio-furniture");
                    assertThat(recResponse.body().status())
                            .isEqualTo(RecommendationStatus.AWAITING_REVIEW.name());
                    assertThat(recResponse.body().proposedChanges()).hasSize(2);
                });
    }

    @Test
    public void testSubmitDecisionApprovesChange() {
        setupMocks();

        var signal = new AnalyticsSignal("outdoor-grills", "click_through_rate", 0.15);

        httpClient.POST("/api/signals")
                .withRequestBody(signal)
                .responseBodyAs(MerchandiserEndpoint.SignalResponse.class)
                .invoke();

        var workflowId = "outdoor-grills-click_through_rate";

        // Wait for AWAITING_REVIEW
        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var rec = httpClient
                            .GET("/api/recommendations/" + workflowId)
                            .responseBodyAs(MerchandiserView.RecommendationEntry.class)
                            .invoke();
                    assertThat(rec.body().status())
                            .isEqualTo(RecommendationStatus.AWAITING_REVIEW.name());
                });

        // Fetch proposed changes and approve each one
        var state = componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::getStatus)
                .invoke();

        for (var change : state.proposedChanges()) {
            var decisionResponse = httpClient
                    .POST("/api/recommendations/" + workflowId + "/decisions")
                    .withRequestBody(new ReviewDecision(change.changeId(), DecisionType.APPROVED, null))
                    .invoke();
            assertThat(decisionResponse.status().isSuccess()).isTrue();
        }

        // All changes should be APPROVED in the view
        Awaitility.await()
                .ignoreExceptions()
                .atMost(15, SECONDS)
                .untilAsserted(() -> {
                    var rec = httpClient
                            .GET("/api/recommendations/" + workflowId)
                            .responseBodyAs(MerchandiserView.RecommendationEntry.class)
                            .invoke();

                    assertThat(rec.body().proposedChanges()).allSatisfy(c ->
                            assertThat(c.status()).isEqualTo(ChangeStatus.APPROVED.name()));
                });
    }

}