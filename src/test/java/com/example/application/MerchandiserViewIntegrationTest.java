package com.example.application;

import akka.javasdk.JsonSupport;
import akka.javasdk.testkit.TestKit;
import akka.javasdk.testkit.TestKitSupport;
import akka.javasdk.testkit.TestModelProvider;
import com.example.domain.AnalyticsSignal;
import com.example.domain.Diagnosis;
import com.example.domain.enums.RecommendationStatus;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for MerchandiserView.
 * Drives the workflow with mocked agents to produce state changes,
 * then verifies the view reflects those changes correctly.
 */
public class MerchandiserViewIntegrationTest extends TestKitSupport {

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
    public void testViewRowCreatedAndUpdatedAsWorkflowProgresses() {
        setupMocks();

        var workflowId = "view-test-" + UUID.randomUUID();
        var signal = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);

        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal);

        // View should reflect AWAITING_REVIEW once both agents complete
        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var entry = componentClient
                            .forView()
                            .method(MerchandiserView::getById)
                            .invoke(workflowId);

                    assertThat(entry).isNotNull();
                    assertThat(entry.workflowId()).isEqualTo(workflowId);
                    assertThat(entry.category()).isEqualTo("outdoor-grills");
                    assertThat(entry.metricName()).isEqualTo("cart_abandonment_rate");
                    assertThat(entry.metricValue()).isEqualTo(0.72);
                    assertThat(entry.status()).isEqualTo(RecommendationStatus.AWAITING_REVIEW.name());
                    assertThat(entry.rootCauses()).hasSize(2);
                    assertThat(entry.proposedChanges()).hasSize(2);
                    assertThat(entry.failureReason()).isEmpty();
                    assertThat(entry.hasPendingSignal()).isFalse();
                });
    }

    @Test
    public void testGetAllReturnsAllActiveWorkflows() {
        setupMocks();

        var workflowId1 = "view-all-test-" + UUID.randomUUID();
        var workflowId2 = "view-all-test-" + UUID.randomUUID();

        componentClient.forWorkflow(workflowId1).method(MerchandiserWorkflow::start)
                .invoke(new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72));
        componentClient.forWorkflow(workflowId2).method(MerchandiserWorkflow::start)
                .invoke(new AnalyticsSignal("patio-furniture", "cart_abandonment_rate", 0.55));

        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var all = componentClient
                            .forView()
                            .method(MerchandiserView::getAll)
                            .invoke();

                    var ids = all.entries().stream()
                            .map(MerchandiserView.RecommendationEntry::workflowId)
                            .toList();
                    assertThat(ids).contains(workflowId1, workflowId2);
                });
    }

    @Test
    public void testGetByStatusFiltersByStatus() {
        setupMocks();

        var workflowId = "view-status-test-" + UUID.randomUUID();

        componentClient.forWorkflow(workflowId).method(MerchandiserWorkflow::start)
                .invoke(new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72));

        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var awaiting = componentClient
                            .forView()
                            .method(MerchandiserView::getByStatus)
                            .invoke(RecommendationStatus.AWAITING_REVIEW.name());

                    assertThat(awaiting.entries()).anyMatch(e -> e.workflowId().equals(workflowId));
                });
    }

    @Test
    public void testViewReflectsPendingSignalFlag() {
        setupMocks();

        var workflowId = "view-pending-test-" + UUID.randomUUID();
        var signal1 = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);
        var signal2 = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.85);

        componentClient.forWorkflow(workflowId).method(MerchandiserWorkflow::start).invoke(signal1);

        // Wait for active state, then queue a second signal
        Awaitility.await()
                .ignoreExceptions()
                .atMost(5, SECONDS)
                .untilAsserted(() -> {
                    var state = componentClient.forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus).invoke();
                    assertThat(state.isActive()).isTrue();
                });

        componentClient.forWorkflow(workflowId).method(MerchandiserWorkflow::start).invoke(signal2);

        // View should show hasPendingSignal = true
        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var entry = componentClient.forView()
                            .method(MerchandiserView::getById).invoke(workflowId);
                    assertThat(entry.hasPendingSignal()).isTrue();
                });
    }
}