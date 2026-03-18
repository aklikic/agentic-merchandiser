package com.example.application;

import akka.Done;
import akka.javasdk.annotations.Component;
import akka.javasdk.annotations.StepName;
import akka.javasdk.client.ComponentClient;
import akka.javasdk.workflow.Workflow;
import com.example.domain.AnalyticsSignal;
import com.example.domain.Diagnosis;
import com.example.domain.ProposedChange;
import com.example.domain.ReviewDecision;
import com.example.domain.enums.ChangeStatus;
import com.example.domain.enums.ChangeType;
import com.example.domain.enums.DecisionType;
import com.example.domain.enums.FailureReason;
import com.example.domain.enums.RecommendationStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static java.time.Duration.ofSeconds;

/**
 * Long-lived, permanent workflow per (category, metricName) pair.
 * Workflow ID = category + "-" + metricName
 *
 * State machine: DIAGNOSING → PROPOSING → AWAITING_REVIEW → COMPLETED | EXPIRED | FAILED
 *
 * The workflow never ends. When a cycle finishes:
 *   - pendingSignal present → immediately start the next cycle with the queued signal
 *   - no pendingSignal     → pause (thenPause) waiting for the next start(signal) call
 *
 * Queue: while active, an incoming start(signal) stores the signal as pendingSignal (newest wins).
 * The pendingSignal is preserved through failures — if a cycle fails and a signal was queued,
 * the next cycle starts automatically using that signal.
 */
@Component(id = "merchandiser-workflow")
public class MerchandiserWorkflow extends Workflow<MerchandiserWorkflow.State> {

    private static final Logger log = LoggerFactory.getLogger(MerchandiserWorkflow.class);

    // ── State ─────────────────────────────────────────────────────────────────

    public record State(
            String workflowId,
            AnalyticsSignal signal,
            Optional<AnalyticsSignal> pendingSignal,
            RecommendationStatus status,
            Diagnosis diagnosis,
            List<ProposedChange> proposedChanges,
            FailureReason failureReason,
            Instant createdAt,
            Instant updatedAt) {

        public boolean isActive() {
            return status == RecommendationStatus.DIAGNOSING
                    || status == RecommendationStatus.PROPOSING
                    || status == RecommendationStatus.AWAITING_REVIEW;
        }

        public boolean allDecided() {
            return !proposedChanges.isEmpty()
                    && proposedChanges.stream().allMatch(c -> c.status() != ChangeStatus.PENDING);
        }

        public State withPendingSignal(AnalyticsSignal s) {
            return new State(workflowId, signal, Optional.of(s), status, diagnosis,
                    proposedChanges, failureReason, createdAt, Instant.now());
        }

        public State withStatus(RecommendationStatus s) {
            return new State(workflowId, signal, pendingSignal, s, diagnosis,
                    proposedChanges, failureReason, createdAt, Instant.now());
        }

        public State withDiagnosis(Diagnosis d) {
            return new State(workflowId, signal, pendingSignal, RecommendationStatus.PROPOSING,
                    d, proposedChanges, failureReason, createdAt, Instant.now());
        }

        public State withProposedChanges(List<ProposedChange> changes) {
            return new State(workflowId, signal, pendingSignal, RecommendationStatus.AWAITING_REVIEW,
                    diagnosis, changes, failureReason, createdAt, Instant.now());
        }

        public State withFailureReason(FailureReason reason) {
            // pendingSignal is intentionally preserved — the queued signal survives failure
            return new State(workflowId, signal, pendingSignal, RecommendationStatus.FAILED,
                    diagnosis, proposedChanges, reason, createdAt, Instant.now());
        }

        public State withDecision(String changeId, DecisionType decision, String reason) {
            var updated = proposedChanges.stream()
                    .map(c -> {
                        if (!c.changeId().equals(changeId)) return c;
                        return decision == DecisionType.APPROVED
                                ? c.withStatus(ChangeStatus.APPROVED)
                                : c.withStatus(ChangeStatus.REJECTED).withRejectionReason(reason);
                    })
                    .toList();
            return new State(workflowId, signal, pendingSignal, status, diagnosis,
                    updated, failureReason, createdAt, Instant.now());
        }
    }

    // ── Constructor ───────────────────────────────────────────────────────────

    private final ComponentClient componentClient;

    public MerchandiserWorkflow(ComponentClient componentClient) {
        this.componentClient = componentClient;
    }

    // ── Settings ──────────────────────────────────────────────────────────────

    @Override
    public WorkflowSettings settings() {
        return WorkflowSettings.builder()
                .stepTimeout(MerchandiserWorkflow::diagnosisStep, ofSeconds(60))
                .stepTimeout(MerchandiserWorkflow::proposalStep, ofSeconds(60))
                .stepRecovery(MerchandiserWorkflow::diagnosisStep,
                        maxRetries(1).failoverTo(MerchandiserWorkflow::toolCallFailStep))
                .stepRecovery(MerchandiserWorkflow::proposalStep,
                        maxRetries(0).failoverTo(MerchandiserWorkflow::guardrailFailStep))
                .build();
    }

    // ── Commands ──────────────────────────────────────────────────────────────

    /**
     * Start a new diagnosis cycle for the given signal.
     *
     * If a cycle is already active, the signal is queued as pendingSignal (newest wins).
     * When the active cycle finishes (complete/expire/fail), the queued signal is picked
     * up automatically and the next cycle starts without any external trigger.
     *
     * If the workflow is paused (idle after a previous cycle), the new cycle starts immediately.
     *
     * Returns the workflow ID (= category + "-" + metricName).
     */
    public Effect<String> start(AnalyticsSignal signal) {
        var workflowId = commandContext().workflowId();

        if (currentState() != null && currentState().isActive()) {
            // Active cycle in progress — queue this signal (newest wins)
            log.info("[{}] Active — queuing new signal for category '{}' metric '{}'",
                    workflowId, signal.category(), signal.metricName());
            return effects()
                    .updateState(currentState().withPendingSignal(signal))
                    .pause()
                    .thenReply(workflowId);
        }

        // No active cycle (first call, or paused after previous cycle) — start immediately
        var now = Instant.now();
        var fresh = new State(
                workflowId,
                signal,
                Optional.empty(),
                RecommendationStatus.DIAGNOSING,
                null,
                List.of(),
                null,
                now,
                now);

        log.info("[{}] Starting diagnosis: category='{}' {}={}",
                workflowId, signal.category(), signal.metricName(), signal.metricValue());

        return effects()
                .updateState(fresh)
                .transitionTo(MerchandiserWorkflow::diagnosisStep)
                .thenReply(workflowId);
    }

    /**
     * Submit a reviewer decision for a single proposed change.
     * Once all proposed changes have been decided, the workflow moves to completeStep.
     * The workflow must be in AWAITING_REVIEW state (paused after proposalStep).
     */
    public Effect<Done> submitDecision(ReviewDecision decision) {
        if (currentState() == null || currentState().status() != RecommendationStatus.AWAITING_REVIEW) {
            return effects().error("Workflow is not awaiting review (status: "
                    + (currentState() == null ? "null" : currentState().status()) + ")");
        }

        var newState = currentState().withDecision(
                decision.changeId(), decision.decision(), decision.reason());

        if (newState.allDecided()) {
            log.info("[{}] All changes decided — completing", newState.workflowId());
            return effects()
                    .updateState(newState)
                    .transitionTo(MerchandiserWorkflow::completeStep)
                    .thenReply(Done.getInstance());
        }

        // Some changes still pending — stay paused
        return effects()
                .updateState(newState)
                .pause()
                .thenReply(Done.getInstance());
    }

    /**
     * Expire the current cycle (called by a TimedAction after the configured expiry period).
     * Transitions to expireStep; the queued signal (if any) is picked up automatically.
     */
    public Effect<Done> expire() {
        if (currentState() == null) {
            return effects().error("Workflow not started");
        }
        log.info("[{}] Expire requested", commandContext().workflowId());
        return effects()
                .updateState(currentState())
                .transitionTo(MerchandiserWorkflow::expireStep)
                .thenReply(Done.getInstance());
    }

    /** Read-only status query. */
    public Effect<State> getStatus() {
        if (currentState() == null) {
            return effects().error("Workflow not found");
        }
        return effects().reply(currentState());
    }

    // ── Steps ─────────────────────────────────────────────────────────────────

    @StepName("diagnosis")
    private StepEffect diagnosisStep() {
        var signal = currentState().signal();
        log.info("[{}] Diagnosing: category='{}' {}={}",
                currentState().workflowId(), signal.category(),
                signal.metricName(), signal.metricValue());

        var diagnosis = componentClient
                .forAgent()
                .inSession(currentState().workflowId())
                .method(DiagnosisAgent::diagnose)
                .invoke(signal);

        return stepEffects()
                .updateState(currentState().withDiagnosis(diagnosis))
                .thenTransitionTo(MerchandiserWorkflow::proposalStep);
    }

    @StepName("proposal")
    private StepEffect proposalStep() {
        var state = currentState();
        var signalSummary = state.signal().metricName() + "=" + state.signal().metricValue()
                + "; root causes: " + String.join("; ", state.diagnosis().rootCauses());

        log.info("[{}] Proposing changes for category '{}'",
                state.workflowId(), state.signal().category());

        var proposal = componentClient
                .forAgent()
                .inSession(state.workflowId())
                .method(ProposalAgent::propose)
                .invoke(new ProposalAgent.ProposalRequest(state.signal().category(), signalSummary));

        var changes = proposal.changes().stream()
                .map(dto -> new ProposedChange(
                        UUID.randomUUID().toString(),
                        ChangeType.valueOf(dto.type()),
                        dto.description(),
                        dto.projectedImpact(),
                        ChangeStatus.PENDING,
                        null))
                .toList();

        log.info("[{}] {} proposed changes — pausing for review", state.workflowId(), changes.size());

        return stepEffects()
                .updateState(state.withProposedChanges(changes))
                .thenPause();
    }

    @StepName("complete")
    private StepEffect completeStep() {
        log.info("[{}] Completed", currentState().workflowId());
        return restartOrIdle(currentState().withStatus(RecommendationStatus.COMPLETED));
    }

    @StepName("expire")
    private StepEffect expireStep() {
        log.info("[{}] Expired", currentState().workflowId());
        return restartOrIdle(currentState().withStatus(RecommendationStatus.EXPIRED));
    }

    /**
     * Failure recovery for diagnosisStep — LLM tool call error after retries exhausted.
     */
    @StepName("tool-call-fail")
    private StepEffect toolCallFailStep() {
        log.warn("[{}] Failed — tool call error", currentState().workflowId());
        return restartOrIdle(currentState().withFailureReason(FailureReason.TOOL_CALL_ERROR));
    }

    /**
     * Failure recovery for proposalStep — guardrail blocked the model response.
     */
    @StepName("guardrail-fail")
    private StepEffect guardrailFailStep() {
        log.warn("[{}] Failed — guardrail violation", currentState().workflowId());
        return restartOrIdle(currentState().withFailureReason(FailureReason.GUARDRAIL_VIOLATION));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Called at the end of every terminal step (complete / expire / fail).
     *
     * If a signal was queued during the active cycle, promote it and restart immediately.
     * Otherwise pause — the workflow stays alive waiting for the next start(signal) call.
     *
     * pendingSignal survives failure because withFailureReason() preserves it explicitly.
     */
    private StepEffect restartOrIdle(State terminalState) {
        if (terminalState.pendingSignal().isPresent()) {
            var pending = terminalState.pendingSignal().get();
            log.info("[{}] Restarting with queued signal: category='{}' metric='{}'",
                    terminalState.workflowId(), pending.category(), pending.metricName());
            var now = Instant.now();
            var fresh = new State(
                    terminalState.workflowId(),
                    pending,
                    Optional.empty(),       // pending promoted to active; queue cleared
                    RecommendationStatus.DIAGNOSING,
                    null,
                    List.of(),
                    null,
                    now,
                    now);
            return stepEffects()
                    .updateState(fresh)
                    .thenTransitionTo(MerchandiserWorkflow::diagnosisStep);
        }
        // No queued signal — go idle until next start(signal)
        return stepEffects()
                .updateState(terminalState)
                .thenPause();
    }
}