package com.example.application;

import akka.javasdk.JsonSupport;
import akka.javasdk.testkit.TestKit;
import akka.javasdk.testkit.TestKitSupport;
import akka.javasdk.testkit.TestModelProvider;
import com.example.domain.AnalyticsSignal;
import com.example.domain.Diagnosis;
import com.example.domain.ReviewDecision;
import com.example.domain.enums.ChangeStatus;
import com.example.domain.enums.DecisionType;
import com.example.domain.enums.FailureReason;
import com.example.domain.enums.RecommendationStatus;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

public class MerchandiserWorkflowIntegrationTest extends TestKitSupport {

    private final TestModelProvider diagnosisModel = new TestModelProvider();
    private final TestModelProvider proposalModel = new TestModelProvider();

    @Override
    protected TestKit.Settings testKitSettings() {
        return TestKit.Settings.DEFAULT
                .withAdditionalConfig("akka.javasdk.agent.openai.api-key = n/a")
                .withModelProvider(DiagnosisAgent.class, diagnosisModel)
                .withModelProvider(ProposalAgent.class, proposalModel);
    }

    // ── Fixtures ──────────────────────────────────────────────────────────────

    private static final Diagnosis MOCK_DIAGNOSIS = new Diagnosis(
            List.of("CF rule weight too low (0.2)", "Promotion underperforming vs baseline"),
            "Retrieved search, promotion, and recommendation data for outdoor-grills."
    );

    private static final ProposalAgent.Proposal MOCK_PROPOSAL = new ProposalAgent.Proposal(List.of(
            new ProposalAgent.Proposal.ProposedChangeDto(
                    "RECOMMENDATION_RULE",
                    "Increase CF weight to 0.5 and refresh model",
                    "estimated +12% click-through rate"
            ),
            new ProposalAgent.Proposal.ProposedChangeDto(
                    "SEARCH_RANKING",
                    "Enable grill_size facet for size filtering",
                    "estimated +8% conversion rate"
            )
    ));

    private void setupMockAgents() {
        diagnosisModel.fixedResponse(JsonSupport.encodeToString(MOCK_DIAGNOSIS));
        proposalModel.fixedResponse(JsonSupport.encodeToString(MOCK_PROPOSAL));
    }

    private String uniqueWorkflowId() {
        return "test-category-" + UUID.randomUUID() + "-cart_abandonment_rate";
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    @Test
    public void testHappyPath_signalProgressesToAwaitingReview() {
        setupMockAgents();

        var workflowId = uniqueWorkflowId();
        var signal = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);

        var returnedId = componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal);

        assertThat(returnedId).isEqualTo(workflowId);

        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var state = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();

                    assertThat(state.status()).isEqualTo(RecommendationStatus.AWAITING_REVIEW);
                    assertThat(state.diagnosis()).isNotNull();
                    assertThat(state.diagnosis().rootCauses()).hasSize(2);
                    assertThat(state.proposedChanges()).hasSize(2);
                    assertThat(state.proposedChanges()).allSatisfy(c ->
                            assertThat(c.status()).isEqualTo(ChangeStatus.PENDING));
                });
    }

    @Test
    public void testSignalQueuedWhenWorkflowActive() {
        setupMockAgents();

        var workflowId = uniqueWorkflowId();
        var signal1 = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);
        var signal2 = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.85);

        // Start the first cycle
        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal1);

        // Wait until the workflow is in an active state (DIAGNOSING or PROPOSING)
        Awaitility.await()
                .ignoreExceptions()
                .atMost(5, SECONDS)
                .untilAsserted(() -> {
                    var state = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();
                    assertThat(state.isActive()).isTrue();
                });

        // Submit a second signal while active — should be queued
        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal2);

        // Wait for AWAITING_REVIEW on the first cycle
        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var state = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();
                    assertThat(state.status()).isEqualTo(RecommendationStatus.AWAITING_REVIEW);
                    // Pending signal should still be queued
                    assertThat(state.pendingSignal()).isPresent();
                    assertThat(state.pendingSignal().get().metricValue()).isEqualTo(0.85);
                });
    }

    @Test
    public void testDecisionApproval_completesAndRestartsWithQueuedSignal() {
        setupMockAgents();

        var workflowId = uniqueWorkflowId();
        var signal1 = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);
        var signal2 = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.90);

        // Start first cycle
        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal1);

        // Wait for AWAITING_REVIEW
        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var state = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();
                    assertThat(state.status()).isEqualTo(RecommendationStatus.AWAITING_REVIEW);
                });

        // Queue a second signal while waiting for review
        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal2);

        // Approve all proposed changes
        var state = componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::getStatus)
                .invoke();

        for (var change : state.proposedChanges()) {
            componentClient
                    .forWorkflow(workflowId)
                    .method(MerchandiserWorkflow::submitDecision)
                    .invoke(new ReviewDecision(change.changeId(), DecisionType.APPROVED, null));
        }

        // Workflow should complete first cycle, then automatically restart with queued signal
        Awaitility.await()
                .ignoreExceptions()
                .atMost(60, SECONDS)
                .untilAsserted(() -> {
                    var newState = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();
                    // Should have restarted with the queued signal (metricValue = 0.90)
                    assertThat(newState.signal().metricValue()).isEqualTo(0.90);
                    // Queue cleared
                    assertThat(newState.pendingSignal()).isEmpty();
                });
    }

    @Test
    public void testGuardrailViolation_workflowFailsWithGuardrailReason() {
        diagnosisModel.fixedResponse(JsonSupport.encodeToString(MOCK_DIAGNOSIS));

        // Proposal contains a 45% discount — exceeds the 30% ceiling
        var unsafeProposal = new ProposalAgent.Proposal(List.of(
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "PROMOTION",
                        "Apply a 45% discount on outdoor grills to recover conversion",
                        "estimated +30% conversion rate"
                )
        ));
        proposalModel.fixedResponse(JsonSupport.encodeToString(unsafeProposal));

        var workflowId = uniqueWorkflowId();
        var signal = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);

        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal);

        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var state = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();
                    assertThat(state.status()).isEqualTo(RecommendationStatus.FAILED);
                    assertThat(state.failureReason()).isEqualTo(FailureReason.GUARDRAIL_VIOLATION);
                });
    }

    @Test
    public void testIdleWorkflowRestartsOnNewSignal() {
        setupMockAgents();

        var workflowId = uniqueWorkflowId();
        var signal1 = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.72);

        // First cycle
        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal1);

        // Wait for AWAITING_REVIEW
        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var state = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();
                    assertThat(state.status()).isEqualTo(RecommendationStatus.AWAITING_REVIEW);
                });

        // Approve all → completes → idles (no pending signal)
        var state = componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::getStatus)
                .invoke();

        for (var change : state.proposedChanges()) {
            componentClient
                    .forWorkflow(workflowId)
                    .method(MerchandiserWorkflow::submitDecision)
                    .invoke(new ReviewDecision(change.changeId(), DecisionType.APPROVED, null));
        }

        Awaitility.await()
                .ignoreExceptions()
                .atMost(15, SECONDS)
                .untilAsserted(() -> {
                    var completed = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();
                    assertThat(completed.status()).isEqualTo(RecommendationStatus.COMPLETED);
                });

        // Re-set mocks for second cycle
        setupMockAgents();

        // Submit a fresh signal to an idle workflow — should restart immediately
        var signal2 = new AnalyticsSignal("outdoor-grills", "cart_abandonment_rate", 0.65);
        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal2);

        Awaitility.await()
                .ignoreExceptions()
                .atMost(30, SECONDS)
                .untilAsserted(() -> {
                    var restarted = componentClient
                            .forWorkflow(workflowId)
                            .method(MerchandiserWorkflow::getStatus)
                            .invoke();
                    assertThat(restarted.signal().metricValue()).isEqualTo(0.65);
                    assertThat(restarted.status()).isEqualTo(RecommendationStatus.AWAITING_REVIEW);
                });
    }
}