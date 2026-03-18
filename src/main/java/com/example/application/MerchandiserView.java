package com.example.application;

import akka.javasdk.annotations.Component;
import akka.javasdk.annotations.Consume;
import akka.javasdk.annotations.Query;
import akka.javasdk.view.TableUpdater;
import akka.javasdk.view.View;

import java.time.Instant;
import java.util.List;

/**
 * View over MerchandiserWorkflow state.
 * Table: recommendations (one row per workflow instance = per category+metric pair)
 *
 * Exposes both snapshot queries and a live-streaming query (streamUpdates = true)
 * so the UI can subscribe to SSE updates as each workflow progresses.
 */
@Component(id = "merchandiser-view")
public class MerchandiserView extends View {

    // ── Row type ──────────────────────────────────────────────────────────────

    public record RecommendationEntry(
            String workflowId,
            String category,
            String metricName,
            double metricValue,
            String status,
            List<String> rootCauses,
            List<ProposedChangeEntry> proposedChanges,
            String failureReason,      // empty string when not failed
            boolean hasPendingSignal,
            Instant createdAt,
            Instant updatedAt) {

        public record ProposedChangeEntry(
                String changeId,
                String type,
                String description,
                String projectedImpact,
                String status,
                String rejectionReason) {}  // empty string when not rejected
    }

    public record RecommendationEntries(List<RecommendationEntry> entries) {}

    // ── Snapshot queries ──────────────────────────────────────────────────────

    @Query("SELECT * FROM recommendations WHERE workflowId = :workflowId")
    public QueryEffect<RecommendationEntry> getById(String workflowId) {
        return queryResult();
    }

    @Query("SELECT * AS entries FROM recommendations")
    public QueryEffect<RecommendationEntries> getAll() {
        return queryResult();
    }

    @Query("SELECT * AS entries FROM recommendations WHERE status = :status")
    public QueryEffect<RecommendationEntries> getByStatus(String status) {
        return queryResult();
    }

    // ── Streaming queries (for SSE) ───────────────────────────────────────────

    /**
     * Returns the current state of a single workflow instance and then
     * streams every subsequent update until the client disconnects.
     * Used by the UI to follow a workflow's progress in real time.
     */
    @Query(
        value = "SELECT * FROM recommendations WHERE workflowId = :workflowId",
        streamUpdates = true
    )
    public QueryStreamEffect<RecommendationEntry> streamById(String workflowId) {
        return queryStreamResult();
    }

    /**
     * Returns all current rows and then streams every insert or update.
     * Used by the UI dashboard to keep the full list up to date.
     */
    @Query(
        value = "SELECT * FROM recommendations",
        streamUpdates = true
    )
    public QueryStreamEffect<RecommendationEntry> streamAll() {
        return queryStreamResult();
    }

    // ── Table updater ─────────────────────────────────────────────────────────

    @Consume.FromWorkflow(MerchandiserWorkflow.class)
    public static class MerchandiserUpdater extends TableUpdater<RecommendationEntry> {

        public Effect<RecommendationEntry> onUpdate(MerchandiserWorkflow.State state) {
            var workflowId = updateContext().eventSubject().orElse("");

            if (state == null) {
                return effects().deleteRow();
            }

            var rootCauses = state.diagnosis() == null
                    ? List.<String>of()
                    : state.diagnosis().rootCauses();

            var changes = state.proposedChanges().stream()
                    .map(c -> new RecommendationEntry.ProposedChangeEntry(
                            c.changeId(),
                            c.type().name(),
                            c.description(),
                            c.projectedImpact(),
                            c.status().name(),
                            c.rejectionReason() == null ? "" : c.rejectionReason()))
                    .toList();

            return effects().updateRow(new RecommendationEntry(
                    workflowId,
                    state.signal().category(),
                    state.signal().metricName(),
                    state.signal().metricValue(),
                    state.status().name(),
                    rootCauses,
                    changes,
                    state.failureReason() == null ? "" : state.failureReason().name(),
                    state.pendingSignal().isPresent(),
                    state.createdAt(),
                    state.updatedAt()));
        }
    }
}