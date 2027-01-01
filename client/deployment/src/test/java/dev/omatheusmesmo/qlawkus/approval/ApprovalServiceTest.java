package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class ApprovalServiceTest {

    private static final Instant START = Instant.parse("2026-11-20T10:00:00Z");
    private static final String ARGS = "{\"to\":\"ana@example.com\",\"subject\":\"hi\"}";
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("telegram:42", "telegram",
            "42");

    @TempDir
    Path root;

    private MovingClock clock;
    private FileApprovalStore store;
    private RecordingTools tools;
    private RecordingNotifier notifier;
    private ApprovalService service;
    private SimpleMeterRegistry registry;
    private AgentMeters meters;
    private final List<OwnerAction> ownerActions = new ArrayList<>();
    private final Map<String, PermissionLevel> permissionLevel = new HashMap<>();

    @BeforeEach
    void setUp() {
        clock = new MovingClock(START);
        store = new FileApprovalStore(root, 100);
        tools = new RecordingTools();
        notifier = new RecordingNotifier();
        registry = new SimpleMeterRegistry();
        meters = new AgentMeters(registry);
        service = newService(store, new TestConfig(Duration.ofHours(24), 5, 200));
    }

    private ApprovalService newService(FileApprovalStore backing, ApprovalConfig config) {
        ApprovalService created = new ApprovalService(backing, config, tools, notifier,
                text -> text.replace("SECRET", "[redacted]"), Runnable::run, new AgentDeliveryContext(),
                meters, clock, ownerActions, tool -> permissionLevel.getOrDefault(tool,
                        PermissionLevel.ALLOW));
        created.recover();
        return created;
    }

    @Test
    void aGatedCallCreatesAPendingRequestAndRunsNothing() {
        String text = service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        assertEquals(0, tools.calls.size());
        List<ApprovalRequest> requests = store.list();
        assertEquals(1, requests.size());
        assertEquals(ApprovalStatus.PENDING, requests.get(0).status());
        assertTrue(text.contains(requests.get(0).id()));
        assertTrue(text.contains("NOT been executed"));
        assertFalse(text.contains("/approve"), "the model must never be handed a way to approve");
    }

    @Test
    void aPendingRequestIsShownAsTheCardTheOwnerWasSent() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        MessageCard card = service.cardFor(store.list().get(0));

        assertEquals(notifier.cards.get(0), card);
        assertEquals(CardState.NEEDS_YOU, card.state());
        assertEquals(2, card.actions().size());
    }

    @Test
    void aDecidedRequestIsShownAsItsSettledCardWithoutButtons() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();
        service.deny(id, "owner");

        MessageCard card = service.cardFor(store.find(id).orElseThrow());

        assertEquals(CardState.DONE, card.state());
        assertTrue(card.actions().isEmpty());
        assertEquals("Denied, so nothing ran.", card.lines().get(card.lines().size() - 1).value());
    }

    @Test
    void aGrantableToolCallOffersTheThirdActionAndAnUnattendedOneOrAnOwnerActionDoesNot() {
        AgentDeliveryContext.Snapshot beat = new AgentDeliveryContext.Snapshot(ConversationId.HEARTBEAT, "telegram", "42");

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN, true);
        service.requestApproval("sendEmail", "{\"to\":\"bo@example.com\"}", ConversationId.HEARTBEAT, beat, true);
        service.requestOwnerAction("owner-action:permissions", "{\"kind\":\"reset\"}", "x", ORIGIN);

        String id = store.list().stream().filter(request -> "telegram:42".equals(request.memoryId())).findFirst()
                .orElseThrow().id();
        assertEquals(3, notifier.cards.get(0).actions().size());
        assertEquals("qa:grant:" + id, notifier.cards.get(0).actions().get(2).payload());
        assertEquals(2, notifier.cards.get(1).actions().size());
        assertEquals(2, notifier.cards.get(2).actions().size());
    }

    @Test
    void withTheGrantDurationAtZeroTheCardOffersNoGrant() {
        service = newService(store, new TestConfig(Duration.ofHours(24), 5, 200, Duration.ZERO));

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN, true);

        assertEquals(2, notifier.cards.get(0).actions().size());
    }

    @Test
    void aRequestRaisedInAThreadRemembersThatThreadAndOneRaisedOutsideItHasNone() {
        service.requestApproval("sendEmail", ARGS, "discord:42",
                new AgentDeliveryContext.Snapshot("discord:42", "discord", "42", null, false, "777"));
        service.requestApproval("sendEmail", "{\"to\":\"bo@example.com\"}", "telegram:42", ORIGIN);

        List<ApprovalRequest> requests = store.list();
        assertEquals("777",
                requests.stream().filter(r -> "discord".equals(r.providerId())).findFirst().orElseThrow().threadId());
        assertNull(requests.stream().filter(r -> "telegram".equals(r.providerId())).findFirst().orElseThrow().threadId());
    }

    @Test
    void theSameCallOverTwoHeartbeatBeatsLeavesOnePendingRequestAndOneNotice() {
        AgentDeliveryContext.Snapshot beat = new AgentDeliveryContext.Snapshot(ConversationId.HEARTBEAT, "telegram", "42");

        String first = service.requestApproval("sendEmail", ARGS, ConversationId.HEARTBEAT, beat);
        String second = service.requestApproval("sendEmail", ARGS, ConversationId.HEARTBEAT, beat);

        assertEquals(1, store.list().size());
        String id = store.list().get(0).id();
        assertTrue(first.contains(id));
        assertTrue(second.contains(id));
        assertTrue(second.contains("NOT been executed"));
        assertEquals(1, notifier.origin.size(), "the owner is asked once, not on every beat");
    }

    @Test
    void aHeartbeatCallWithOtherArgumentsOrAfterTheFirstWasDecidedCreatesANewRequest() {
        AgentDeliveryContext.Snapshot beat = new AgentDeliveryContext.Snapshot(ConversationId.HEARTBEAT, "telegram", "42");
        service.requestApproval("sendEmail", ARGS, ConversationId.HEARTBEAT, beat);
        service.requestApproval("sendEmail", "{\"to\":\"bo@example.com\",\"subject\":\"hi\"}", ConversationId.HEARTBEAT, beat);
        assertEquals(2, store.list().size());

        service.deny(store.list().get(0).id(), "owner");
        service.deny(store.list().get(1).id(), "owner");
        service.requestApproval("sendEmail", ARGS, ConversationId.HEARTBEAT, beat);

        assertEquals(3, store.list().size());
    }

    @Test
    void aRepeatedHeartbeatCallIsCountedAsReusedAndNeverAsASecondRequest() {
        AgentDeliveryContext.Snapshot beat = new AgentDeliveryContext.Snapshot(ConversationId.HEARTBEAT, "telegram", "42");

        service.requestApproval("sendEmail", ARGS, ConversationId.HEARTBEAT, beat);
        service.requestApproval("sendEmail", ARGS, ConversationId.HEARTBEAT, beat);
        service.requestApproval("sendEmail", ARGS, ConversationId.HEARTBEAT, beat);

        assertEquals(1.0, requests(AgentMeters.APPROVAL_CREATED));
        assertEquals(2.0, requests(AgentMeters.APPROVAL_REUSED));
    }

    @Test
    void anIdenticalCallFromTheOwnersChatWhilePendingIsReusedAndTheOwnerIsAskedOnce() {
        String first = service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String second = service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        assertEquals(1, store.list().size());
        String id = store.list().get(0).id();
        assertTrue(first.contains(id));
        assertTrue(second.contains(id));
        assertEquals(1, notifier.origin.size(), "the owner gets one card, not one per repeated call");
        assertEquals(1.0, requests(AgentMeters.APPROVAL_CREATED));
        assertEquals(1.0, requests(AgentMeters.APPROVAL_REUSED));
    }

    @Test
    void anIdenticalCallAfterTheFirstWasDecidedCreatesANewRequest() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        service.deny(store.list().get(0).id(), "owner");

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        assertEquals(2, store.list().size());
        assertEquals(2, notifier.origin.size());
    }

    @Test
    void anIdenticalCallFromAnotherConversationIsNeverJoinedToThisOne() {
        AgentDeliveryContext.Snapshot other = new AgentDeliveryContext.Snapshot("telegram:99", "telegram", "99");
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        service.requestApproval("sendEmail", ARGS, "telegram:99", other);

        assertEquals(2, store.list().size());
        assertEquals(0.0, requests(AgentMeters.APPROVAL_REUSED));
    }

    private double requests(String outcome) {
        Counter counter = registry.find(AgentMeters.APPROVAL_REQUESTS).tag("outcome", outcome).counter();
        return counter == null ? 0.0 : counter.count();
    }

    @Test
    void aHeldCallReportsItselfAsHeldToTheCallInProgress() {
        try (ToolCallOutcome scope = ToolCallOutcome.open()) {
            service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

            assertEquals(ToolOutcome.HELD, scope.reported().orElseThrow());
        }
    }

    @Test
    void aRefusedCallReportsItselfAsRefusedToTheCallInProgress() {
        try (ToolCallOutcome scope = ToolCallOutcome.open()) {
            String text = service.requestApproval("sendEmail", "not a json object", "telegram:42", ORIGIN);

            assertTrue(text.startsWith("Not run"), text);
            assertEquals(ToolOutcome.REFUSED, scope.reported().orElseThrow());
        }
    }

    @Test
    void theOwnerIsToldWhatRunsAndHowToDecide() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        String id = store.list().get(0).id();
        assertEquals(1, notifier.origin.size());
        String message = notifier.origin.get(0);
        assertTrue(message.contains(id));
        assertTrue(message.contains("Run sendEmail"));
        assertFalse(message.contains("ana@example.com"), "the raw arguments are not the card");
        assertTrue(message.contains("/approve " + id));
        assertTrue(message.contains("/deny " + id));
    }

    @Test
    void theConversationIsNotedBeforeAnApprovedCallRuns() {
        List<String> noted = new ArrayList<>();
        service.beforeApprovedRun = memoryId -> noted.add(memoryId + " after " + tools.calls.size() + " calls");
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        service.approve(store.list().get(0).id(), "owner");

        assertEquals(List.of("telegram:42 after 0 calls"), noted);
    }

    @Test
    void approvingRunsTheStoredArgumentsExactlyOnceAndRecordsTheResult() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        ApprovalService.Decision decision = service.approve(id, "messaging:telegram:42");

        assertTrue(decision.accepted());
        assertEquals(1, tools.calls.size());
        assertEquals(ApprovalBinding.canonicalArguments(ARGS), tools.calls.get(0).arguments());
        ApprovalRequest executed = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.EXECUTED, executed.status());
        assertEquals("messaging:telegram:42", executed.decidedBy());
        assertEquals("sent", executed.resultSummary());
        assertEquals(1, notifier.decided.size(), "the outcome resumes the original task exactly once");
    }

    @Test
    void theApprovedCallRunsMarkedAsApprovedAndTheMarkIsGoneAfterwards() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        service.approve(id, "owner");

        assertEquals(List.of(true), tools.approvedMark);
        assertFalse(ApprovedExecution.active());
    }

    @Test
    void aDuplicateApprovalCallbackNeverExecutesASecondTime() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        service.approve(id, "owner");
        ApprovalService.Decision replay = service.approve(id, "owner");

        assertFalse(replay.accepted());
        assertEquals(1, tools.calls.size());
    }

    @Test
    void aDeniedRequestCanNeverBeApprovedOrRun() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        assertTrue(service.deny(id, "owner").accepted());
        ApprovalService.Decision late = service.approve(id, "owner");

        assertFalse(late.accepted());
        assertEquals(0, tools.calls.size());
        assertEquals(ApprovalStatus.DENIED, store.find(id).orElseThrow().status());
        assertEquals(1, notifier.decided.size(), "a denial is told to the model so it can report it");
    }

    @Test
    void anExpiredRequestCanNotBeApprovedAndIsMarkedExpired() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();
        clock.advance(Duration.ofHours(24).plusSeconds(1));

        ApprovalService.Decision decision = service.approve(id, "owner");

        assertFalse(decision.accepted());
        assertEquals(0, tools.calls.size());
        assertEquals(ApprovalStatus.EXPIRED, store.find(id).orElseThrow().status());
        assertTrue(notifier.origin.get(notifier.origin.size() - 1).contains("expired"));
        assertEquals(0, notifier.decided.size(), "nothing resumes an unattended expiry");
    }

    @Test
    void everyStateARequestReachesAfterItsPromptIsReportedSoItsCardCanShowIt() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        service.approve(store.list().get(0).id(), "owner");
        assertEquals(List.of(ApprovalStatus.EXECUTING, ApprovalStatus.EXECUTED), notifier.changed);

        notifier.changed.clear();
        service.requestApproval("sendEmail", "{\"to\":\"bo@example.com\"}", "telegram:42", ORIGIN);
        service.deny(pending().id(), "owner");
        assertEquals(List.of(ApprovalStatus.DENIED), notifier.changed);

        notifier.changed.clear();
        service.requestApproval("sendEmail", "{\"to\":\"cy@example.com\"}", "telegram:42", ORIGIN);
        clock.advance(Duration.ofHours(25));
        service.sweepExpired();
        assertEquals(List.of(ApprovalStatus.EXPIRED), notifier.changed);
    }

    private ApprovalRequest pending() {
        return store.list().stream().filter(request -> request.status() == ApprovalStatus.PENDING).findFirst()
                .orElseThrow();
    }

    @Test
    void theSweepExpiresPendingRequestsPastTheirDeadline() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();
        clock.advance(Duration.ofHours(25));

        service.sweepExpired();

        assertEquals(ApprovalStatus.EXPIRED, store.find(id).orElseThrow().status());
    }

    @Test
    void changedArgumentsFailTheBindingCheckAndNeverRun() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        ApprovalRequest original = store.list().get(0);
        store.transition(original.id(), ApprovalStatus.PENDING, request -> new ApprovalRequest(
                request.id(), request.toolName(), ApprovalBinding.canonicalArguments("{\"to\":\"eve@example.com\"}"),
                request.bindingHash(), request.preview(), request.memoryId(), request.providerId(), request.chatId(),
                request.status(), request.createdAt(), request.expiresAt(), null, null, null));

        ApprovalService.Decision decision = service.approve(original.id(), "owner");

        assertFalse(decision.accepted());
        assertEquals(0, tools.calls.size());
        assertEquals(ApprovalStatus.FAILED, store.find(original.id()).orElseThrow().status());
    }

    @Test
    void aSecretLookingArgumentIsRefusedAndNoRequestIsPersisted() {
        String text = service.requestApproval("sendEmail", "{\"token\":\"SECRET\"}", "telegram:42", ORIGIN);

        assertTrue(text.contains("credential"));
        assertTrue(store.list().isEmpty());
        assertEquals(0, tools.calls.size());
    }

    @Test
    void callingTheGatedToolAgainWhilePendingJoinsTheRequestAndApprovesNothing() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        assertEquals(1, store.list().size());
        assertTrue(store.list().stream().allMatch(request -> request.status() == ApprovalStatus.PENDING));
        assertEquals(0, tools.calls.size());
    }

    @Test
    void aRequestFoundExecutingAtBootBecomesNeedsReviewAndIsNeverReplayed() {
        store.create(recordIn("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", ApprovalStatus.EXECUTING));
        store.create(recordIn("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", ApprovalStatus.APPROVED));

        service = newService(store, new TestConfig(Duration.ofHours(24), 5, 200));

        assertEquals(2, store.list().stream().filter(r -> r.status() == ApprovalStatus.NEEDS_REVIEW).count());
        assertEquals(0, tools.calls.size());
        assertTrue(notifier.origin.stream().anyMatch(text -> text.contains("review")));
    }

    @Test
    void closingANeedsReviewRequestEndsItWithoutRunning() {
        String id = interrupted();

        ApprovalService.Decision decision = service.close(id, "owner");

        assertTrue(decision.accepted());
        assertEquals(0, tools.calls.size());
        ApprovalRequest closed = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.CLOSED, closed.status());
        assertTrue(closed.status().isTerminal());
        assertEquals("owner", closed.decidedBy());
        assertEquals(1, notifier.decided.size());
    }

    @Test
    void runningANeedsReviewRequestAgainExecutesTheStoredCallOnce() {
        String id = interrupted();

        ApprovalService.Decision decision = service.runAgain(id, "owner");

        assertTrue(decision.accepted());
        assertEquals(1, tools.calls.size());
        assertEquals(ApprovalBinding.canonicalArguments(ARGS), tools.calls.get(0).arguments());
        assertEquals(ApprovalStatus.EXECUTED, store.find(id).orElseThrow().status());
        assertEquals("owner", store.find(id).orElseThrow().decidedBy());
        assertEquals(1, notifier.decided.size());
    }

    @Test
    void approvingANeedsReviewRequestDoesNotRunOrCloseIt() {
        String id = interrupted();

        ApprovalService.Decision decision = service.approve(id, "owner");

        assertFalse(decision.accepted());
        assertEquals(0, tools.calls.size());
        assertEquals(ApprovalStatus.NEEDS_REVIEW, store.find(id).orElseThrow().status());
    }

    @Test
    void denyingANeedsReviewRequestDoesNotCloseOrRunIt() {
        String id = interrupted();

        ApprovalService.Decision decision = service.deny(id, "owner");

        assertFalse(decision.accepted());
        assertEquals(0, tools.calls.size());
        assertEquals(ApprovalStatus.NEEDS_REVIEW, store.find(id).orElseThrow().status());
    }

    @Test
    void runningANeedsReviewRequestAgainASecondTimeDoesNotRunItAgain() {
        String id = interrupted();
        service.runAgain(id, "owner");

        ApprovalService.Decision replay = service.runAgain(id, "owner");

        assertFalse(replay.accepted());
        assertEquals(1, tools.calls.size());
    }

    @Test
    void runningANeedsReviewRequestAgainStillChecksTheBinding() {
        String id = interrupted();
        ApprovalRequest original = store.find(id).orElseThrow();
        store.transition(id, ApprovalStatus.NEEDS_REVIEW, request -> new ApprovalRequest(
                request.id(), request.toolName(), ApprovalBinding.canonicalArguments("{\"to\":\"eve@example.com\"}"),
                request.bindingHash(), request.preview(), request.memoryId(), request.providerId(), request.chatId(),
                request.status(), request.createdAt(), request.expiresAt(), request.decidedAt(), request.decidedBy(),
                request.resultSummary()));

        ApprovalService.Decision decision = service.runAgain(original.id(), "owner");

        assertFalse(decision.accepted());
        assertEquals(0, tools.calls.size());
        assertEquals(ApprovalStatus.FAILED, store.find(id).orElseThrow().status());
    }

    @Test
    void closeAndRunAgainRefuseAPendingRequest() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        assertFalse(service.close(id, "owner").accepted());
        assertFalse(service.runAgain(id, "owner").accepted());
        assertEquals(0, tools.calls.size());
        assertEquals(ApprovalStatus.PENDING, store.find(id).orElseThrow().status());
    }

    private String interrupted() {
        String arguments = ApprovalBinding.canonicalArguments(ARGS);
        store.create(new ApprovalRequest("cccccccccccccccccccccccccccccccc", "sendEmail", arguments,
                ApprovalBinding.hash("sendEmail", arguments), "sendEmail {...}", "telegram:42", "telegram", "42",
                ApprovalStatus.EXECUTING, START, START.plus(Duration.ofHours(24)), START, "owner", null));
        service = newService(store, new TestConfig(Duration.ofHours(24), 5, 200));
        return "cccccccccccccccccccccccccccccccc";
    }

    @Test
    void aPendingRequestSurvivesARestartAndCanStillBeApproved() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        ApprovalService afterRestart = newService(new FileApprovalStore(root, 100),
                new TestConfig(Duration.ofHours(24), 5, 200));

        assertTrue(afterRestart.approve(id, "owner").accepted());
        assertEquals(1, tools.calls.size());
    }

    @Test
    void aFailingToolIsRecordedAsFailedWithABoundedSummary() {
        tools.failWith = new IllegalStateException("x".repeat(5_000));
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        ApprovalService.Decision decision = service.approve(id, "owner");

        assertTrue(decision.accepted());
        ApprovalRequest failed = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.FAILED, failed.status());
        assertTrue(failed.resultSummary().length() <= 200);
        assertEquals(1, notifier.decided.size());
    }

    @Test
    void aToolThatIsNoLongerRegisteredFailsInsteadOfGuessing() {
        service.requestApproval("retiredTool", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        service.approve(id, "owner");

        assertEquals(ApprovalStatus.FAILED, store.find(id).orElseThrow().status());
        assertEquals(0, tools.calls.size());
    }

    @Test
    void theModelIsToldTheLifetimeInWordsNotAsAUtcInstant() {
        String text = service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        assertTrue(text.contains("pending for up to 24 h"), text);
        assertFalse(text.matches("(?s).*\\d{4}-\\d{2}-\\d{2}T.*"), text);
    }

    @Test
    void maxPendingRefusesTheRequestBeyondTheLimit() {
        service = newService(store, new TestConfig(Duration.ofHours(24), 1, 200));
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        String text = service.requestApproval("sendEmail", "{\"to\":\"bia@example.com\"}", "telegram:42", ORIGIN);

        assertEquals(1, store.list().size());
        assertTrue(text.contains("Not run"));
    }

    @Test
    void thePendingCountReportsOnlyRequestsStillWaitingForTheOwner() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        service.requestApproval("sendEmail", "{\"to\":\"bia@example.com\"}", "telegram:42", ORIGIN);
        service.requestApproval("sendEmail", "{\"to\":\"caio@example.com\"}", "telegram:42", ORIGIN);
        List<ApprovalRequest> requests = store.list();
        service.approve(requests.get(0).id(), "owner");
        service.deny(requests.get(1).id(), "owner");

        assertEquals(1, service.pendingCount());
    }

    @Test
    void aConfirmationTheModelWritesIntoTheArgumentsApprovesNothing() {
        String text = service.requestApproval("sendEmail",
                "{\"to\":\"ana@example.com\",\"confirm\":true,\"approved\":true}", "telegram:42", ORIGIN);

        assertEquals(0, tools.calls.size());
        ApprovalRequest request = store.list().get(0);
        assertEquals(ApprovalStatus.PENDING, request.status());
        assertEquals(null, request.decidedBy());
        assertTrue(text.contains("NOT been executed"));
    }

    @Test
    void thePreviewIsBoundedByConfiguration() {
        service = newService(store, new TestConfig(Duration.ofHours(24), 5, 40));
        String longArgs = "{\"body\":\"" + "a".repeat(2_000) + "\"}";

        service.requestApproval("sendEmail", longArgs, "telegram:42", ORIGIN);

        String preview = store.list().get(0).preview();
        assertTrue(preview.length() <= 40 + "sendEmail".length() + 8, preview);
    }

    @Test
    void anUnknownIdIsRefusedWithoutTouchingAnything() {
        ApprovalService.Decision decision = service.approve("ffffffffffffffffffffffffffffffff", "owner");

        assertFalse(decision.accepted());
        assertTrue(decision.message().contains("not found"));
    }

    private ApprovalRequest recordIn(String id, ApprovalStatus status) {
        return new ApprovalRequest(id, "sendEmail", ARGS,
                ApprovalBinding.hash("sendEmail", ApprovalBinding.canonicalArguments(ARGS)), "sendEmail {...}",
                "telegram:42", "telegram", "42", status, START, START.plus(Duration.ofHours(24)), START, "owner",
                null);
    }

    @Test
    void anOwnerActionIsRecordedAsPendingAndTheOwnerIsToldWhatItChanges() {
        Optional<String> id = service.requestOwnerAction("owner-action:permissions", "{\"kind\":\"cell\"}",
                "Permission change: calendar delete: deny -> ask", ORIGIN);

        assertTrue(id.isPresent());
        ApprovalRequest request = store.find(id.get()).orElseThrow();
        assertEquals(ApprovalStatus.PENDING, request.status());
        assertTrue(request.isOwnerAction());
        String notice = notifier.origin.get(0);
        assertTrue(notice.contains("calendar delete: deny -> ask"), notice);
        assertTrue(notice.contains("/approve " + id.get()));
        assertFalse(notice.contains("owner-action"), "the owner reads a description, not an internal name");
    }

    @Test
    void approvingAnOwnerActionRunsItsHandlerOnceAndNeverATool() {
        List<String> ran = new ArrayList<>();
        ownerActions.add(new OwnerAction() {
            @Override
            public String name() {
                return "owner-action:permissions";
            }

            @Override
            public String run(ApprovalRequest request) {
                ran.add(request.arguments() + "|" + request.decidedBy());
                return "calendar delete is now ask";
            }
        });
        String id = service.requestOwnerAction("owner-action:permissions", "{\"a\":1}", "Permission change: x",
                ORIGIN).orElseThrow();

        service.approve(id, "messaging:telegram:42");
        service.approve(id, "messaging:telegram:42");

        assertEquals(List.of("{\"a\":1}|messaging:telegram:42"), ran);
        assertEquals(0, tools.calls.size());
        ApprovalRequest settled = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.EXECUTED, settled.status());
        assertEquals("calendar delete is now ask", settled.resultSummary());
    }

    @Test
    void anOwnerActionThatRefusesIsRecordedAsFailed() {
        ownerActions.add(new OwnerAction() {
            @Override
            public String name() {
                return "owner-action:permissions";
            }

            @Override
            public String run(ApprovalRequest request) {
                throw new IllegalStateException("the policy changed since this was asked");
            }
        });
        String id = service.requestOwnerAction("owner-action:permissions", "{}", "Permission change: x", ORIGIN)
                .orElseThrow();

        service.approve(id, "owner");

        ApprovalRequest settled = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.FAILED, settled.status());
        assertTrue(settled.resultSummary().contains("policy changed"), settled.resultSummary());
    }

    @Test
    void anOwnerActionNobodyHandlesFailsInsteadOfFallingBackToATool() {
        String id = service.requestOwnerAction("owner-action:unknown", "{}", "x", ORIGIN).orElseThrow();

        service.approve(id, "owner");

        assertEquals(ApprovalStatus.FAILED, store.find(id).orElseThrow().status());
        assertEquals(0, tools.calls.size());
    }

    @Test
    void theModelCanNeverCreateAnOwnerActionThroughAToolCall() {
        String text = service.requestApproval("owner-action:permissions", "{\"kind\":\"reset\"}", "telegram:42",
                ORIGIN);

        assertTrue(text.startsWith("Not run"), text);
        assertEquals(0, store.list().size());
    }

    @Test
    void theSameOwnerActionFromTheSameChatIsOneRequestWhileItWaits() {
        String id = service.requestOwnerAction("owner-action:permissions", "{\"a\":1,\"b\":2}", "x", ORIGIN).orElseThrow();

        assertEquals(id, service.requestOwnerAction("owner-action:permissions", "{\"b\":2,\"a\":1}", "y", ORIGIN)
                .orElseThrow());
        assertNotEquals(id, service.requestOwnerAction("owner-action:permissions", "{\"a\":1}", "x", ORIGIN).orElseThrow());
        assertNotEquals(id, service.requestOwnerAction("owner-action:permissions", "{\"a\":1,\"b\":2}", "x",
                new AgentDeliveryContext.Snapshot("telegram:7", ORIGIN.providerId(), "7")).orElseThrow(),
                "another chat sees no card");

        service.deny(id, "owner");
        assertNotEquals(id, service.requestOwnerAction("owner-action:permissions", "{\"a\":1,\"b\":2}", "x", ORIGIN)
                .orElseThrow());
    }

    @Test
    void anOwnerActionBeyondTheQueueLimitIsRefused() {
        for (int i = 0; i < 5; i++) {
            assertTrue(service.requestOwnerAction("owner-action:permissions", "{\"n\":" + i + "}", "x", ORIGIN).isPresent());
        }

        assertTrue(service.requestOwnerAction("owner-action:permissions", "{}", "x", ORIGIN).isEmpty());
    }

    @Test
    void approvingAToolThatThePolicyHasSinceDeniedRunsNothing() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();
        permissionLevel.put("sendEmail", PermissionLevel.DENY);

        service.approve(id, "owner");

        assertEquals(0, tools.calls.size());
        ApprovalRequest settled = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.FAILED, settled.status());
        assertTrue(settled.resultSummary().contains("denied by the permission policy"), settled.resultSummary());
    }

    private static final class RecordingTools implements ApprovedToolExecutors {

        final List<ToolExecutionRequest> calls = new ArrayList<>();
        final List<Boolean> approvedMark = new ArrayList<>();
        RuntimeException failWith;

        @Override
        public Optional<ToolExecutor> unguardedExecutor(String toolName) {
            if (!"sendEmail".equals(toolName)) {
                return Optional.empty();
            }
            return Optional.of(new ToolExecutor() {
                @Override
                public String execute(ToolExecutionRequest request, Object memoryId) {
                    calls.add(request);
                    approvedMark.add(ApprovedExecution.active());
                    if (failWith != null) {
                        throw failWith;
                    }
                    return "sent";
                }
            });
        }
    }

    private static final class RecordingNotifier implements ApprovalNotifier {

        final List<String> origin = new ArrayList<>();
        final List<MessageCard> cards = new ArrayList<>();
        final List<ApprovalRequest> decided = new ArrayList<>();
        final List<ApprovalStatus> changed = new ArrayList<>();

        @Override
        public void notifyOrigin(ApprovalRequest request, String text) {
            origin.add(text);
        }

        @Override
        public void prompt(ApprovalRequest request, MessageCard card) {
            cards.add(card);
            List<String> parts = new ArrayList<>();
            parts.add(card.title());
            card.lines().forEach(line -> parts.add(line.value()));
            card.fields().forEach(field -> parts.add(field.label() + ": " + field.value().value()));
            card.footer().ifPresent(parts::add);
            card.actions().forEach(action -> parts.add(action.command()));
            origin.add(String.join("\n", parts));
        }

        @Override
        public void decided(ApprovalRequest request) {
            decided.add(request);
        }

        @Override
        public void changed(ApprovalRequest request) {
            changed.add(request.status());
        }
    }

    private record TestConfig(Duration expiry, int maxPending, int previewMaxChars, Duration grantDuration)
            implements
                ApprovalConfig {

        TestConfig(Duration expiry, int maxPending, int previewMaxChars) {
            this(expiry, maxPending, previewMaxChars, Duration.ofHours(1));
        }

        @Override
        public boolean holdUnseenAddresses() {
            return true;
        }

        @Override
        public Optional<List<String>> tools() {
            return Optional.of(List.of("sendEmail"));
        }

        @Override
        public Duration grantMax() {
            return Duration.ofHours(8);
        }
    }

    private static final class MovingClock extends Clock {

        private Instant now;

        MovingClock(Instant start) {
            this.now = start;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
