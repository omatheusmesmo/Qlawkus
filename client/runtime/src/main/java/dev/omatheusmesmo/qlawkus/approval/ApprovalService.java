package dev.omatheusmesmo.qlawkus.approval;

import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.APPROVED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.CLOSED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.DENIED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.EXECUTED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.EXECUTING;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.EXPIRED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.FAILED;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.NEEDS_REVIEW;
import static dev.omatheusmesmo.qlawkus.approval.ApprovalStatus.PENDING;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ReplyLanguageResolver;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.ToolPermissions;
import dev.omatheusmesmo.qlawkus.tool.shell.ProjectVerifications;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;
import io.quarkus.runtime.Startup;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * Owns the lifecycle of gated tool calls: records them, decides them on the owner's word, runs an
 * approved call exactly once, and reports what happened.
 *
 * <p>
 * The safety rests on three rules. A request is only ever moved by a compare-and-set from the status
 * the caller read, so a second callback finds the request already decided and does nothing. An approval
 * recomputes the binding hash from the stored arguments before it runs, so arguments changed after the
 * owner was asked are refused. And a request interrupted mid-execution is marked {@code NEEDS_REVIEW}
 * at boot and never replayed, because the process cannot tell whether the external effect happened.
 */
@Startup
@ApplicationScoped
public class ApprovalService implements ApprovalGate {

    static final int SUMMARY_MAX_CHARS = 200;

    private static final String REQUEST_ID_SHAPE = "ids are 32 lower-case hex characters";
    private static final String BINDING_SUMMARY = "the arguments changed after the owner was asked; not run";
    private static final String DENIED_SUMMARY = "denied by the owner; not run";
    private static final String EXPIRED_SUMMARY = "expired without a decision; not run";
    private static final String REVIEW_SUMMARY = "the process stopped before the outcome was recorded; not replayed";
    private static final String CLOSED_SUMMARY = "closed by the owner after review; not run again";
    private static final String RUNNING_SUMMARY = "running";
    private static final HexFormat HEX = HexFormat.of();

    /**
     * The result of a decision. {@code request} is null only when no request has that id.
     */
    public record Decision(boolean accepted, ApprovalRequest request, String message) {
    }

    private record Settlement(ApprovalStatus status, String summary) {
    }

    private final ApprovalStore store;
    private final ApprovalConfig config;
    private final ApprovedToolExecutors tools;
    private final ApprovalNotifier notifier;
    private final UnaryOperator<String> redactor;
    private final Executor executor;
    private final AgentDeliveryContext delivery;
    private final AgentMeters meters;
    private final Clock clock;
    private final Iterable<OwnerAction> ownerActions;
    private final ToolPermissions permissions;
    private final ApprovalCardFactory cards;
    private final Function<String, String> languages;
    private final Function<String, String> decidedLanguages;
    private final HeldPrompts heldPrompts;
    private final SecureRandom random = new SecureRandom();
    Consumer<String> beforeApprovedRun = memoryId -> {
    };

    @Inject
    public ApprovalService(ApprovalStore store, ApprovalConfig config, ApprovedToolExecutors tools,
            ApprovalNotifier notifier, SecretRedactor redactor, AgentDeliveryContext delivery, AgentMeters meters,
            Instance<OwnerAction> ownerActions, ToolPermissions permissions,
            @Any Instance<ApprovalSummary> summaries, ReplyLanguageResolver replyLanguages,
            ProjectVerifications verifications) {
        this(store, config, tools, notifier, redactor::redact, ApprovalService::runOnWorker, delivery, meters,
                Clock.systemUTC(), ownerActions, permissions, summaries, replyLanguages::settledLanguage,
                replyLanguages::lastDecided);
        this.beforeApprovedRun = verifications::begin;
    }

    ApprovalService(ApprovalStore store, ApprovalConfig config, ApprovedToolExecutors tools,
            ApprovalNotifier notifier, UnaryOperator<String> redactor, Executor executor,
            AgentDeliveryContext delivery, AgentMeters meters, Clock clock, Iterable<OwnerAction> ownerActions,
            ToolPermissions permissions) {
        this(store, config, tools, notifier, redactor, executor, delivery, meters, clock, ownerActions,
                permissions, List.of());
    }

    ApprovalService(ApprovalStore store, ApprovalConfig config, ApprovedToolExecutors tools,
            ApprovalNotifier notifier, UnaryOperator<String> redactor, Executor executor,
            AgentDeliveryContext delivery, AgentMeters meters, Clock clock, Iterable<OwnerAction> ownerActions,
            ToolPermissions permissions, Iterable<ApprovalSummary> summaries) {
        this(store, config, tools, notifier, redactor, executor, delivery, meters, clock, ownerActions, permissions,
                summaries, memoryId -> null, memoryId -> null);
    }

    ApprovalService(ApprovalStore store, ApprovalConfig config, ApprovedToolExecutors tools,
            ApprovalNotifier notifier, UnaryOperator<String> redactor, Executor executor,
            AgentDeliveryContext delivery, AgentMeters meters, Clock clock, Iterable<OwnerAction> ownerActions,
            ToolPermissions permissions, Iterable<ApprovalSummary> summaries, Function<String, String> languages,
            Function<String, String> decidedLanguages) {
        this.languages = languages;
        this.decidedLanguages = decidedLanguages;
        this.cards = new ApprovalCardFactory(summaries, ownerActions, redactor, SUMMARY_MAX_CHARS);
        this.store = store;
        this.config = config;
        this.tools = tools;
        this.notifier = notifier;
        this.heldPrompts = new HeldPrompts(notifier);
        this.redactor = redactor;
        this.executor = executor;
        this.delivery = delivery;
        this.meters = meters;
        this.clock = clock;
        this.ownerActions = ownerActions;
        this.permissions = permissions;
    }

    @Override
    public String requestApproval(String toolName, String rawArguments, String memoryId,
            AgentDeliveryContext.Snapshot origin) {
        return requestApproval(toolName, rawArguments, memoryId, origin, false);
    }

    @Override
    public String requestApproval(String toolName, String rawArguments, String memoryId,
            AgentDeliveryContext.Snapshot origin, boolean grantable) {
        Optional<UnattendedHolds.Hold> hold = UnattendedHolds.take();
        if (toolName != null && toolName.startsWith(OwnerAction.PREFIX)) {
            return refused("that name is reserved for the owner's own actions");
        }
        String canonical;
        try {
            canonical = ApprovalBinding.canonicalArguments(rawArguments);
        } catch (IllegalArgumentException e) {
            return refused("the arguments are not a JSON object");
        }
        if (!redactor.apply(canonical).equals(canonical)) {
            return refused("the arguments look like they contain a credential, and credentials are never stored "
                    + "in an approval request; reference the secret from the vault instead");
        }
        Instant now = clock.instant();
        String binding = ApprovalBinding.hash(toolName, canonical);
        Optional<ApprovalRequest> repeated = pendingRequestInConversation(binding, memoryId, now);
        if (repeated.isPresent()) {
            meters.approvalRequest(AgentMeters.APPROVAL_REUSED);
            ToolCallOutcome.report(ToolOutcome.HELD);
            logHeld(hold, toolName, repeated.get().id(), true);
            return modelNotice(repeated.get());
        }
        if (pendingCount() >= config.maxPending()) {
            return refused("too many requests are already waiting for the owner");
        }
        ApprovalRequest request = new ApprovalRequest(newId(), toolName, canonical,
                binding, preview(toolName, canonical), memoryId,
                origin.providerId(), origin.chatId(), origin.threadId(), PENDING, now, now.plus(config.expiry()), null, null,
                null);
        store.create(request);
        meters.approvalRequest(AgentMeters.APPROVAL_CREATED);
        ToolCallOutcome.report(ToolOutcome.HELD);
        Log.infof("Approval request %s created for tool %s", request.id(), toolName);
        logHeld(hold, toolName, request.id(), false);
        String language = languages.apply(memoryId);
        MessageCard card = cards.prompt(request, hold, permissions.levelOf(toolName) == PermissionLevel.ASK, language,
                grantFor(request, memoryId, grantable));
        if (!heldPrompts.hold(new HeldPrompts.Held(request, card, language))) {
            notifier.prompt(request, card, language);
        }
        return modelNotice(request);
    }

    /** The lifetime of the grant the card may offer, or empty for a call no grant may cover. */
    private Optional<Duration> grantFor(ApprovalRequest request, String memoryId, boolean grantable) {
        return grantable && !request.isOwnerAction() && !ConversationId.isUnattended(memoryId)
                ? ApprovalConfig.grantFor(config)
                : Optional.empty();
    }

    private static void logHeld(Optional<UnattendedHolds.Hold> hold, String toolName, String requestId,
            boolean reused) {
        if (hold.filter(held -> UnattendedHolds.REASON_OUTSIDE_CONTENT.equals(held.reason())).isPresent()) {
            Log.infof("Call held after outside content readWith=%s tool=%s request=%s reused=%s", hold.get().readWith(),
                    toolName, requestId, reused);
            return;
        }
        if (hold.filter(held -> UnattendedHolds.REASON_AGENT_DOUBT.equals(held.reason())).isPresent()) {
            Log.infof("Call held because the agent asked tool=%s request=%s reused=%s", toolName, requestId, reused);
            return;
        }
        if (hold.filter(held -> UnattendedHolds.REASON_SESSION_PAIR.equals(held.reason())).isPresent()) {
            Log.infof("Call held for session pair approval tool=%s request=%s reused=%s", toolName, requestId, reused);
            return;
        }
        hold.ifPresent(held -> Log.infof("Unattended call held source=%s reason=%s tool=%s request=%s reused=%s",
                held.source(), held.reason(), toolName, requestId, reused));
    }

    private Optional<ApprovalRequest> pendingRequestInConversation(String binding, String memoryId, Instant now) {
        if (memoryId == null) {
            return Optional.empty();
        }
        return store.list().stream()
                .filter(request -> request.status() == PENDING && memoryId.equals(request.memoryId())
                        && binding.equals(request.bindingHash()) && request.expiresAt().isAfter(now))
                .findFirst();
    }

    @Override
    public Optional<String> requestOwnerAction(String action, String arguments, String preview,
            AgentDeliveryContext.Snapshot origin) {
        if (action == null || !action.startsWith(OwnerAction.PREFIX)) {
            throw new IllegalArgumentException("An owner action name starts with " + OwnerAction.PREFIX);
        }
        String canonical = ApprovalBinding.canonicalArguments(arguments);
        String binding = ApprovalBinding.hash(action, canonical);
        Instant now = clock.instant();
        Optional<ApprovalRequest> repeated = pendingOwnerAction(binding, origin, now);
        if (repeated.isPresent()) {
            meters.approvalRequest(AgentMeters.APPROVAL_REUSED);
            return repeated.map(ApprovalRequest::id);
        }
        if (pendingCount() >= config.maxPending()) {
            meters.approvalRequest(AgentMeters.APPROVAL_REFUSED);
            return Optional.empty();
        }
        String shown = bounded(preview);
        ApprovalRequest request = new ApprovalRequest(newId(), action, canonical,
                binding, shown, null, origin.providerId(), origin.chatId(), origin.threadId(),
                PENDING,
                now, now.plus(config.expiry()), null, null, null);
        store.create(request);
        meters.approvalRequest(AgentMeters.APPROVAL_CREATED);
        Log.infof("Approval request %s created for owner action %s", request.id(), action);
        String language = languages.apply(origin.memoryId());
        notifier.prompt(request, cards.prompt(request, Optional.empty(), false, language, Optional.empty()), language);
        return Optional.of(request.id());
    }

    private Optional<ApprovalRequest> pendingOwnerAction(String binding, AgentDeliveryContext.Snapshot origin, Instant now) {
        return store.list().stream()
                .filter(request -> request.status() == PENDING && binding.equals(request.bindingHash())
                        && request.expiresAt().isAfter(now) && Objects.equals(origin.providerId(), request.providerId())
                        && Objects.equals(origin.chatId(), request.chatId())
                        && Objects.equals(origin.threadId(), request.threadId()))
                .findFirst();
    }

    /**
     * Approves a pending request and runs it. The decision is recorded before the call starts, so a
     * second approval, or a denial arriving meanwhile, finds the request already decided.
     */
    public Decision approve(String id, String actor) {
        if (store.find(id).isEmpty()) {
            return notFound();
        }
        Instant now = clock.instant();
        Optional<ApprovalRequest> decided = store.transition(id, PENDING, request -> decideApproval(request, now, actor));
        if (decided.isEmpty()) {
            return alreadyDecided(id);
        }
        ApprovalRequest settled = decided.get();
        if (settled.status() == EXPIRED) {
            notifier.changed(settled);
            meters.approvalDecision(AgentMeters.DECISION_EXPIRED);
            notifier.notifyOrigin(settled, expiredNotice(settled));
            return new Decision(false, settled, "Approval request " + id + " expired; nothing was run.");
        }
        return release(settled, "approved", "Approval accepted; the action is running and its outcome will follow.");
    }

    /** Refuses a pending request. A denied request can never be approved or run afterwards. */
    public Decision deny(String id, String actor) {
        Decision decision = recordDenial(id, actor);
        if (decision.accepted()) {
            notifier.decided(decision.request());
        }
        return decision;
    }

    /** Keep each decision independent, but publish its batch only after the accepted denials are durable. */
    public List<Decision> denyBatch(List<String> ids, String actor) {
        List<Decision> decisions = new ArrayList<>();
        try {
            for (String id : ids) {
                decisions.add(recordDenial(id, actor));
            }
            return decisions;
        } finally {
            notifier.deniedBatch(decisions.stream().filter(Decision::accepted).map(Decision::request).toList());
        }
    }

    private Decision recordDenial(String id, String actor) {
        if (store.find(id).isEmpty()) {
            return notFound();
        }
        Instant now = clock.instant();
        Optional<ApprovalRequest> decided = store.transition(id, PENDING, request -> isExpired(request, now)
                ? expire(request, now)
                : request.decide(DENIED, now, actor).settle(DENIED, DENIED_SUMMARY));
        if (decided.isEmpty()) {
            return alreadyDecided(id);
        }
        ApprovalRequest settled = decided.get();
        notifier.changed(settled);
        if (settled.status() == EXPIRED) {
            meters.approvalDecision(AgentMeters.DECISION_EXPIRED);
            notifier.notifyOrigin(settled, expiredNotice(settled));
            return new Decision(false, settled, "Approval request " + id + " expired; nothing was run.");
        }
        meters.approvalDecision(AgentMeters.DECISION_DENIED);
        Log.infof("Approval request %s denied", id);
        return new Decision(true, settled, "Denied; the action will not run.");
    }

    /**
     * Closes a request a restart left for review. Nothing runs. {@code approve} and {@code deny} stay on
     * {@code PENDING}, so an old card cannot finish this review.
     */
    public Decision close(String id, String actor) {
        if (store.find(id).isEmpty()) {
            return notFound();
        }
        Instant now = clock.instant();
        Optional<ApprovalRequest> decided = store.transition(id, NEEDS_REVIEW,
                request -> request.decide(CLOSED, now, actor).settle(CLOSED, CLOSED_SUMMARY));
        if (decided.isEmpty()) {
            return alreadyDecided(id);
        }
        ApprovalRequest settled = decided.get();
        notifier.changed(settled);
        notifier.decided(settled);
        Log.infof("Approval request %s closed after review", id);
        return new Decision(true, settled, "Closed; the interrupted call was not run again.");
    }

    /**
     * Runs again the stored call of a request a restart left for review. The binding is checked as on the
     * first approval. The first try may already have had its effect, so this is a distinct owner action.
     */
    public Decision runAgain(String id, String actor) {
        if (store.find(id).isEmpty()) {
            return notFound();
        }
        Instant now = clock.instant();
        Optional<ApprovalRequest> decided = store.transition(id, NEEDS_REVIEW,
                request -> approveIfBound(request, now, actor));
        if (decided.isEmpty()) {
            return alreadyDecided(id);
        }
        return release(decided.get(), "run again after review",
                "The stored call is running again and its outcome will follow.");
    }

    /** Runs the stored call of a request just decided, unless its arguments no longer match what was asked. */
    private Decision release(ApprovalRequest settled, String how, String message) {
        String id = settled.id();
        if (settled.status() == FAILED) {
            notifier.changed(settled);
            meters.approvalDecision(AgentMeters.DECISION_REFUSED);
            notifier.notifyOrigin(settled, bindingNotice(settled));
            return new Decision(false, settled, "Refused: the arguments no longer match request " + id
                    + "; nothing was run.");
        }
        Optional<ApprovalRequest> running = store.transition(id, APPROVED, request -> request.settle(EXECUTING,
                RUNNING_SUMMARY));
        if (running.isEmpty()) {
            return alreadyDecided(id);
        }
        meters.approvalDecision(AgentMeters.DECISION_APPROVED);
        Log.infof("Approval request %s %s; running tool %s", id, how, settled.toolName());
        ApprovalRequest started = running.get();
        notifier.changed(started);
        executor.execute(() -> execute(started));
        return new Decision(true, started, message);
    }

    public List<ApprovalRequest> list() {
        return store.list();
    }

    /**
     * The card that shows {@code request} to the owner on a surface that draws it later, such as the console: the
     * prompt as it was sent while the request waits, and the settled card once it is decided. The hold's context
     * line is not stored, so a card rebuilt here can lack that one line.
     */
    public MessageCard cardFor(ApprovalRequest request) {
        boolean matrixAsks = !request.isOwnerAction()
                && permissions.levelOf(request.toolName()) == PermissionLevel.ASK;
        String language = decidedLanguages.apply(request.memoryId());
        MessageCard prompt = cards.prompt(request, Optional.empty(), matrixAsks, language, Optional.empty());
        return request.status() == ApprovalStatus.PENDING ? prompt : ApprovalCards.settled(prompt, request, language);
    }

    public Optional<ApprovalRequest> find(String id) {
        return store.find(id);
    }

    /**
     * Marks requests that were interrupted at boot. A request left {@code EXECUTING} or {@code APPROVED}
     * was in flight when the process died, so whether its effect happened is unknown. It is never run
     * again here; it waits for the owner's review.
     */
    @PostConstruct
    void recover() {
        for (ApprovalRequest request : store.list()) {
            if (request.status() != EXECUTING && request.status() != APPROVED) {
                continue;
            }
            store.transition(request.id(), request.status(), interrupted -> interrupted.settle(NEEDS_REVIEW,
                    REVIEW_SUMMARY)).ifPresent(review -> {
                        meters.approvalNeedsReview();
                        Log.warnf("Approval request %s was interrupted while %s; marked needs-review and not replayed",
                                review.id(), request.status());
                        notifier.changed(review);
                        notifier.notifyOrigin(review, reviewNotice(review));
                    });
        }
    }

    @Scheduled(identity = "approval-expiry", every = "60s", concurrentExecution = ConcurrentExecution.SKIP)
    public void sweepExpired() {
        Instant now = clock.instant();
        for (ApprovalRequest request : store.list()) {
            if (request.status() == PENDING && isExpired(request, now)) {
                store.transition(request.id(), PENDING, pending -> expire(pending, now)).ifPresent(expired -> {
                    meters.approvalDecision(AgentMeters.DECISION_EXPIRED);
                    notifier.changed(expired);
                    notifier.notifyOrigin(expired, expiredNotice(expired));
                });
            }
        }
    }

    private void execute(ApprovalRequest running) {
        Settlement settlement = runTool(running);
        ApprovalRequest settled = store.transition(running.id(), EXECUTING,
                request -> request.settle(settlement.status(), settlement.summary()))
                .orElseGet(() -> {
                    Log.warnf("Approval request %s left EXECUTING by someone else; outcome not recorded", running.id());
                    return running;
                });
        meters.approvalExecution(settlement.status() == EXECUTED
                ? AgentMeters.EXECUTION_EXECUTED
                : AgentMeters.EXECUTION_FAILED);
        Log.infof("Approval request %s finished with status %s", running.id(), settlement.status());
        notifier.changed(settled);
        notifier.decided(settled);
    }

    private Settlement runTool(ApprovalRequest running) {
        AgentDeliveryContext.Snapshot previous = delivery.snapshot();
        delivery.set(running.memoryId(), running.providerId(), running.chatId(), running.threadId(), false);
        try {
            Optional<OwnerAction> action = ownerAction(running.toolName());
            if (running.isOwnerAction()) {
                if (action.isEmpty()) {
                    return new Settlement(FAILED, "no handler for this action; not run");
                }
                return new Settlement(EXECUTED, bounded(redactor.apply(action.get().run(running))));
            }
            if (permissions.levelOf(running.toolName()) == PermissionLevel.DENY) {
                return new Settlement(FAILED, "denied by the permission policy since it was asked; not run");
            }
            Optional<ToolExecutor> executorOfTool = tools.unguardedExecutor(running.toolName());
            if (executorOfTool.isEmpty()) {
                return new Settlement(FAILED, "the tool is not registered; not run");
            }
            ToolExecutionRequest call = ToolExecutionRequest.builder()
                    .name(running.toolName())
                    .arguments(running.arguments())
                    .build();
            InvocationContext context = InvocationContext.builder().chatMemoryId(running.memoryId()).build();
            beforeApprovedRun.accept(running.memoryId());
            ToolExecutionResult result = ApprovedExecution
                    .run(() -> executorOfTool.get().executeWithContext(call, context));
            return new Settlement(result.isError() ? FAILED : EXECUTED, bounded(redactor.apply(result.resultText())));
        } catch (RuntimeException e) {
            return new Settlement(FAILED,
                    bounded(redactor.apply(e.getClass().getSimpleName() + ": " + e.getMessage())));
        } finally {
            delivery.restore(previous);
        }
    }

    private Optional<OwnerAction> ownerAction(String name) {
        for (OwnerAction action : ownerActions) {
            if (action.name().equals(name)) {
                return Optional.of(action);
            }
        }
        return Optional.empty();
    }

    private ApprovalRequest decideApproval(ApprovalRequest request, Instant now, String actor) {
        if (isExpired(request, now)) {
            return expire(request, now);
        }
        return approveIfBound(request, now, actor);
    }

    private ApprovalRequest approveIfBound(ApprovalRequest request, Instant now, String actor) {
        if (!ApprovalBinding.hash(request.toolName(), request.arguments()).equals(request.bindingHash())) {
            return request.decide(FAILED, now, actor).settle(FAILED, BINDING_SUMMARY);
        }
        return request.decide(APPROVED, now, actor);
    }

    private static ApprovalRequest expire(ApprovalRequest request, Instant now) {
        return request.decide(EXPIRED, now, null).settle(EXPIRED, EXPIRED_SUMMARY);
    }

    private static boolean isExpired(ApprovalRequest request, Instant now) {
        return !now.isBefore(request.expiresAt());
    }

    @Override
    public int pendingCount() {
        return (int) store.list().stream().filter(request -> request.status() == PENDING).count();
    }

    private String preview(String toolName, String canonical) {
        int max = config.previewMaxChars();
        String shown = canonical.length() <= max ? canonical : canonical.substring(0, max) + "...";
        return toolName + " " + shown;
    }

    private String newId() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return HEX.formatHex(bytes);
    }

    private String refused(String reason) {
        meters.approvalRequest(AgentMeters.APPROVAL_REFUSED);
        ToolCallOutcome.report(ToolOutcome.REFUSED);
        return "Not run: " + reason + ". No approval request was created.";
    }

    private String modelNotice(ApprovalRequest request) {
        return "Not run: the tool " + request.toolName() + " needs owner approval. Approval request "
                + request.id() + " is pending for up to "
                + ApprovalCards.relative(Duration.between(request.createdAt(), request.expiresAt()))
                + ". The action has NOT been executed. "
                + "Do not retry it and do not ask for confirmation in chat: the owner decides outside this "
                + "conversation, and the outcome is passed back to you when this task resumes. If several actions "
                + "are held in this turn, the owner is shown them together once the turn ends and decides them "
                + "together, so do not describe them one at a time or in an order.";
    }

    private static String expiredNotice(ApprovalRequest request) {
        return "Approval request " + request.id() + " for " + request.toolName()
                + " expired without a decision; the action did not run.";
    }

    private static String bindingNotice(ApprovalRequest request) {
        return "Approval request " + request.id() + " for " + request.toolName()
                + " was refused: its arguments changed after the owner was asked, so the action did not run.";
    }

    private static String reviewNotice(ApprovalRequest request) {
        return "Approval request " + request.id() + " for " + request.toolName()
                + " was interrupted while it ran. It is not known whether the action completed, so it was not "
                + "replayed; the owner needs to review it before anything else is done.";
    }

    private Decision notFound() {
        return new Decision(false, null, "Approval request not found.");
    }

    private Decision alreadyDecided(String id) {
        return store.find(id)
                .map(request -> new Decision(false, request, "Approval request is already "
                        + request.status().name().toLowerCase(Locale.ROOT) + "; nothing was run."))
                .orElseGet(this::notFound);
    }

    private static String bounded(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= SUMMARY_MAX_CHARS ? text : text.substring(0, SUMMARY_MAX_CHARS - 3) + "...";
    }

    private static void runOnWorker(Runnable task) {
        Infrastructure.getDefaultWorkerPool().execute(() -> inRequestContext(task));
    }

    private static void inRequestContext(Runnable task) {
        ManagedContext requestContext = Arc.container().requestContext();
        boolean activated = false;
        if (!requestContext.isActive()) {
            requestContext.activate();
            activated = true;
        }
        try {
            task.run();
        } finally {
            if (activated) {
                requestContext.terminate();
            }
        }
    }
}
