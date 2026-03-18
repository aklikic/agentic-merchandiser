package com.example.api;

import akka.javasdk.annotations.Acl;
import akka.javasdk.annotations.http.Get;
import akka.javasdk.annotations.http.HttpEndpoint;
import akka.javasdk.annotations.http.Post;
import akka.javasdk.client.ComponentClient;
import akka.javasdk.http.AbstractHttpEndpoint;
import akka.javasdk.http.HttpResponses;
import com.example.application.MerchandiserView;
import com.example.application.MerchandiserWorkflow;
import com.example.domain.AnalyticsSignal;
import com.example.domain.ReviewDecision;

import java.time.Instant;

@HttpEndpoint("/api")
@Acl(allow = @Acl.Matcher(principal = Acl.Principal.ALL))
public class MerchandiserEndpoint extends AbstractHttpEndpoint {

    private final ComponentClient componentClient;

    public MerchandiserEndpoint(ComponentClient componentClient) {
        this.componentClient = componentClient;
    }

    public record SignalResponse(String workflowId) {}

    // ── Signals ───────────────────────────────────────────────────────────────

    /**
     * Submit an analytics signal. Starts a new diagnosis cycle or queues the signal
     * if a cycle is already active for this category+metric pair.
     * Returns the stable workflowId (= category + "-" + metricName).
     */
    @Post("/signals")
    public SignalResponse submitSignal(AnalyticsSignal signal) {
        var workflowId = signal.category() + "-" + signal.metricName();
        var returnedId = componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal);
        return new SignalResponse(returnedId);
    }

    // ── Snapshot queries ──────────────────────────────────────────────────────

    @Get("/recommendations")
    public MerchandiserView.RecommendationEntries getAllRecommendations() {
        return componentClient
                .forView()
                .method(MerchandiserView::getAll)
                .invoke();
    }

    @Get("/recommendations/{workflowId}")
    public MerchandiserView.RecommendationEntry getRecommendation(String workflowId) {
        return componentClient
                .forView()
                .method(MerchandiserView::getById)
                .invoke(workflowId);
    }

    // ── Streaming (SSE) ───────────────────────────────────────────────────────

    /**
     * Stream live updates for all recommendations.
     * Returns current rows first, then emits updates as workflow states change.
     * Browser EventSource: GET /api/recommendations/stream
     */
    @Get("/recommendations/stream")
    public akka.http.javadsl.model.HttpResponse streamAllRecommendations() {
        var source = componentClient
                .forView()
                .stream(MerchandiserView::streamAll)
                .entriesSource(requestContext().lastSeenSseEventId().map(Instant::parse));
        return HttpResponses.serverSentEventsForView(source);
    }

    /**
     * Stream live updates for a single workflow instance.
     * Returns current state first, then emits every state transition.
     * Browser EventSource: GET /api/recommendations/{workflowId}/stream
     */
    @Get("/recommendations/{workflowId}/stream")
    public akka.http.javadsl.model.HttpResponse streamRecommendation(String workflowId) {
        var source = componentClient
                .forView()
                .stream(MerchandiserView::streamById)
                .entriesSource(workflowId, requestContext().lastSeenSseEventId().map(Instant::parse));
        return HttpResponses.serverSentEventsForView(source);
    }

    // ── Review decisions ──────────────────────────────────────────────────────

    /**
     * Submit a reviewer decision for a proposed change.
     * The workflow must be in AWAITING_REVIEW state.
     */
    @Post("/recommendations/{workflowId}/decisions")
    public akka.http.javadsl.model.HttpResponse submitDecision(String workflowId, ReviewDecision decision) {
        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::submitDecision)
                .invoke(decision);
        return HttpResponses.ok();
    }
}