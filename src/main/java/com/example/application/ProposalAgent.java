package com.example.application;

import akka.javasdk.agent.Agent;
import akka.javasdk.annotations.Component;
import akka.javasdk.annotations.Description;
import com.example.application.platform.AnalyticsService;
import java.util.List;

/**
 * Proposal specialist agent.
 * Reads the diagnosis from shared session memory (written by DiagnosisAgent)
 * and proposes 2-3 concrete corrective changes with projected impact.
 * Session is shared with DiagnosisAgent via the workflow ID.
 */
@Component(id = "proposal-agent")
public class ProposalAgent extends Agent {

    private static final String SYSTEM_MESSAGE = """
            You are a merchandising proposal specialist. The diagnosis from this session describes
            root causes for an analytics anomaly in a product category. Propose 2-3 specific
            corrective changes to resolve the identified issues. For each change specify:
            - type: one of SEARCH_RANKING, RECOMMENDATION_RULE, or PROMOTION
            - description: a plain-language description of exactly what to change
            - projectedImpact: an estimated effect on key metrics (e.g. "estimated +8% click-through")
            Be conservative and precise. Do not propose promotion discounts exceeding 30%.
            """.stripIndent();

    public record ProposalRequest(String category, String signalSummary) {}

    public record Proposal(List<ProposedChangeDto> changes) {
        public record ProposedChangeDto(
                @Description("One of: SEARCH_RANKING, RECOMMENDATION_RULE, PROMOTION") String type,
                @Description("Plain-language description of the exact change to make") String description,
                @Description("Estimated effect on key metrics, e.g. 'estimated +8% click-through'") String projectedImpact) {}
    }

    private final AnalyticsService analyticsService;

    public ProposalAgent(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    public Effect<Proposal> propose(ProposalRequest request) {
        String userMessage = """
                Based on the diagnosis in this session, propose corrective changes for category '%s'.
                Signal summary: %s
                Use your tool to retrieve historical performance baseline for context.
                """.formatted(request.category(), request.signalSummary());

        return effects()
                .systemMessage(SYSTEM_MESSAGE)
                .tools(analyticsService)
                .userMessage(userMessage)
                .responseConformsTo(Proposal.class)
                .thenReply();
    }
}