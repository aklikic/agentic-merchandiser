package com.example.application;

import akka.javasdk.JsonSupport;
import akka.javasdk.testkit.TestKit;
import akka.javasdk.testkit.TestKitSupport;
import akka.javasdk.testkit.TestModelProvider;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ProposalAgentTest extends TestKitSupport {

    private final TestModelProvider proposalModel = new TestModelProvider();

    @Override
    protected TestKit.Settings testKitSettings() {
        return TestKit.Settings.DEFAULT
                .withAdditionalConfig("akka.javasdk.agent.openai.api-key = n/a")
                .withModelProvider(ProposalAgent.class, proposalModel);
    }

    @Test
    public void testProposeReturnsStructuredChanges() {
        var expectedProposal = new ProposalAgent.Proposal(List.of(
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "RECOMMENDATION_RULE",
                        "Increase collaborative filtering weight from 0.2 to 0.5 and refresh model",
                        "estimated +12% click-through rate"
                ),
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "SEARCH_RANKING",
                        "Enable grill_size facet to help shoppers filter by size",
                        "estimated +8% conversion rate"
                )
        ));
        proposalModel.fixedResponse(JsonSupport.encodeToString(expectedProposal));

        var request = new ProposalAgent.ProposalRequest(
                "outdoor-grills",
                "cart_abandonment_rate=0.72; root causes: CF weight low; grill_size facet disabled"
        );
        var sessionId = UUID.randomUUID().toString();

        var result = componentClient
                .forAgent()
                .inSession(sessionId)
                .method(ProposalAgent::propose)
                .invoke(request);

        assertThat(result.changes()).hasSize(2);
        assertThat(result.changes().get(0).type()).isEqualTo("RECOMMENDATION_RULE");
        assertThat(result.changes().get(1).type()).isEqualTo("SEARCH_RANKING");
        assertThat(result.changes()).allSatisfy(c -> {
            assertThat(c.description()).isNotBlank();
            assertThat(c.projectedImpact()).isNotBlank();
        });
    }

    @Test
    public void testProposalNeverExceedsThreeChanges() {
        // Even when the model suggests 3, we should get at most 3 (spec constraint)
        var expectedProposal = new ProposalAgent.Proposal(List.of(
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "SEARCH_RANKING", "Boost brand relevance weight", "estimated +5% CTR"),
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "RECOMMENDATION_RULE", "Refresh CF model", "estimated +10% engagement"),
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "PROMOTION", "Add 15% discount on top grills", "estimated +18% conversion")
        ));
        proposalModel.fixedResponse(JsonSupport.encodeToString(expectedProposal));

        var request = new ProposalAgent.ProposalRequest(
                "outdoor-grills",
                "cart_abandonment_rate=0.72; root causes: multiple issues detected"
        );
        var sessionId = UUID.randomUUID().toString();

        var result = componentClient
                .forAgent()
                .inSession(sessionId)
                .method(ProposalAgent::propose)
                .invoke(request);

        assertThat(result.changes()).hasSizeLessThanOrEqualTo(3);
    }

    @Test
    public void testGuardrailBlocksDiscountExceedingCeiling() {
        // Model returns a proposal with 40% discount — guardrail should block it
        var unsafeProposal = new ProposalAgent.Proposal(List.of(
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "PROMOTION",
                        "Apply a 40% discount on outdoor grills to recover conversion",
                        "estimated +25% conversion rate"
                )
        ));
        proposalModel.fixedResponse(JsonSupport.encodeToString(unsafeProposal));

        var request = new ProposalAgent.ProposalRequest(
                "outdoor-grills",
                "cart_abandonment_rate=0.72; root causes: weak promotion performance"
        );

        assertThatThrownBy(() ->
                componentClient
                        .forAgent()
                        .inSession(UUID.randomUUID().toString())
                        .method(ProposalAgent::propose)
                        .invoke(request)
        ).isInstanceOf(Exception.class);
    }

    @Test
    public void testGuardrailPassesDiscountWithinCeiling() {
        var safeProposal = new ProposalAgent.Proposal(List.of(
                new ProposalAgent.Proposal.ProposedChangeDto(
                        "PROMOTION",
                        "Apply a 20% discount on compact grills through Memorial Day",
                        "estimated +15% conversion rate"
                )
        ));
        proposalModel.fixedResponse(JsonSupport.encodeToString(safeProposal));

        var request = new ProposalAgent.ProposalRequest(
                "outdoor-grills",
                "cart_abandonment_rate=0.72; root causes: weak promotion performance"
        );

        var result = componentClient
                .forAgent()
                .inSession(UUID.randomUUID().toString())
                .method(ProposalAgent::propose)
                .invoke(request);

        assertThat(result.changes()).hasSize(1);
        assertThat(result.changes().get(0).type()).isEqualTo("PROMOTION");
    }
}