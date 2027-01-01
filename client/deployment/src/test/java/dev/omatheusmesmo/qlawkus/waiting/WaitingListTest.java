package dev.omatheusmesmo.qlawkus.waiting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.ApprovalTestSupport;
import dev.omatheusmesmo.qlawkus.approval.FileApprovalStore;
import dev.omatheusmesmo.qlawkus.approval.OwnerAction;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import dev.omatheusmesmo.qlawkus.task.TaskView;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.SpendStatus;
import tools.jackson.databind.ObjectMapper;

class WaitingListTest {

    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("telegram:42",
            "telegram", "42");
    private static final String TOKEN = "sk-exampletokenvalue123456";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path root;

    private FileApprovalStore store;
    private ApprovalService approvals;
    private final List<OwnerAction> ownerActions = new ArrayList<>();
    private final List<TaskView> tasks = new ArrayList<>();
    private SpendGate spending;
    private WaitingDismissals dismissed;
    private WaitingList list;

    @BeforeEach
    void setUp() {
        store = new FileApprovalStore(root.resolve("approvals"), 100);
        approvals = ApprovalTestSupport.service(store, CLOCK, ownerActions);
        spending = mock(SpendGate.class);
        when(spending.status()).thenReturn(idleSpend());
        dismissed = new WaitingDismissals(root.resolve("waiting"));
        list = listOf(new ApprovalWaiting(approvals), new TaskWaiting(() -> List.copyOf(tasks)),
                new SpendWaiting(spending));
    }

    @Test
    void aPendingApprovalAppearsAndLeavesWhenItIsApproved() {
        approvals.requestApproval("sendEmail", "{\"to\":\"owner@example.com\"}", "telegram:42", ORIGIN);
        String id = store.list().getFirst().id();

        WaitingSnapshot waiting = list.snapshot();
        assertEquals(1, waiting.total());
        assertEquals(WaitingKind.APPROVAL, waiting.items().getFirst().kind());
        assertEquals(id, waiting.items().getFirst().id());
        assertFalse(waiting.items().getFirst().dismissible());
        assertTrue(waiting.items().getFirst().actions().stream().anyMatch(action -> "approve".equals(action.name())));

        approvals.approve(id, "owner");

        assertEquals(0, list.snapshot().total());
    }

    @Test
    void aPendingOwnerActionAppearsAsItsOwnKind() {
        String id = approvals.requestOwnerAction("owner-action:permissions", "{\"kind\":\"cell\"}",
                "Permission change: calendar delete", ORIGIN).orElseThrow();

        WaitingEntry item = list.snapshot().items().getFirst();
        assertEquals(WaitingKind.OWNER_ACTION, item.kind());
        assertEquals(id, item.id());
        assertEquals("Confirm permissions", item.summary());
        assertFalse(item.dismissible());
    }

    @Test
    void aPausedTaskAppearsUntilItIsResumedOrCancelled() {
        tasks.add(task("qlawkus-task-paused", "Send the weekly digest", TaskStatus.PAUSED, false));

        WaitingEntry paused = list.snapshot().items().getFirst();
        assertEquals(WaitingKind.TASK_PAUSED, paused.kind());
        assertEquals("qlawkus-task-paused", paused.id());
        assertTrue(paused.summary().contains("weekly digest"));
        assertFalse(paused.dismissible());

        tasks.clear();
        assertEquals(0, list.snapshot().total());
    }

    @Test
    void aMissedTaskAppearsUntilItIsCancelled() {
        tasks.add(task("qlawkus-task-missed", "Remind me to stretch", TaskStatus.MISSED, true));

        WaitingEntry missed = list.snapshot().items().getFirst();
        assertEquals(WaitingKind.INTERRUPTED, missed.kind());
        assertEquals("qlawkus-task-missed", missed.id());
        assertFalse(missed.dismissible());
        assertTrue(missed.actions().stream().anyMatch(action -> "cancel".equals(action.name())));

        tasks.clear();
        assertEquals(0, list.snapshot().total());
    }

    @Test
    void aNeedsReviewApprovalAppearsUntilItIsDismissed() {
        store.create(review("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"));

        WaitingEntry review = list.snapshot().items().getFirst();
        assertEquals(WaitingKind.INTERRUPTED, review.kind());
        assertTrue(review.dismissible());

        list.dismiss(review.key());

        assertEquals(0, list.snapshot().total());
    }

    @Test
    void dismissingAPendingApprovalIsRefused() {
        approvals.requestApproval("sendEmail", "{\"to\":\"owner@example.com\"}", "telegram:42", ORIGIN);
        String key = list.snapshot().items().getFirst().key();

        WaitingRefused refused = assertThrows(WaitingRefused.class, () -> list.dismiss(key));
        assertEquals(409, refused.status());
        assertEquals(1, list.snapshot().total());
    }

    @Test
    void aDismissedCrewShowsAgainAfterARetryThatFails() {
        Instant first = NOW.minusSeconds(60);
        Instant second = NOW.minusSeconds(10);
        list = listOf(new FixedSource(crewStopped("crew-1", first)));

        WaitingEntry shown = list.snapshot().items().getFirst();
        list.dismiss(shown.key());
        assertEquals(0, list.snapshot().total());

        list = listOf(new FixedSource(crewStopped("crew-1", second)));
        WaitingSnapshot again = list.snapshot();
        assertEquals(1, again.total());
        assertEquals(WaitingKind.CREW_STOPPED, again.items().getFirst().kind());
        assertEquals(second, again.items().getFirst().since());
    }

    @Test
    void aSecretArgumentNeverAppearsInTheList() {
        store.create(held("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "sendEmail",
                "{\"to\":\"owner@example.com\",\"body\":\"" + TOKEN + "\"}", TOKEN));
        ownerActions.add(new OwnerAction() {
            @Override
            public String name() {
                return "owner-action:permissions";
            }

            @Override
            public String run(ApprovalRequest request) {
                return "done";
            }

            @Override
            public Optional<ApprovalEffect> describe(ApprovalRequest request) {
                throw new IllegalStateException("describe failed");
            }
        });
        approvals.requestOwnerAction("owner-action:permissions", "{\"kind\":\"cell\"}", TOKEN, ORIGIN);
        tasks.add(task("qlawkus-task-secret", "Call with " + TOKEN, TaskStatus.PAUSED, false));

        String json = JSON.writeValueAsString(list.snapshot());
        assertFalse(json.contains(TOKEN), json);
        assertTrue(list.snapshot().items().stream().noneMatch(item -> item.summary().contains(TOKEN)));
    }

    @Test
    void aSourceThatThrowsLeavesTheOtherItemsAndNamesItself() {
        approvals.requestApproval("sendEmail", "{\"to\":\"owner@example.com\"}", "telegram:42", ORIGIN);
        list = listOf(new ApprovalWaiting(approvals), new BrokenSource());

        WaitingSnapshot waiting = list.snapshot();
        assertEquals(1, waiting.total());
        assertEquals(List.of("BrokenSource"), waiting.incomplete());
    }

    @Test
    void aDismissedItemStaysHiddenWhenItsSourceFailedDuringAnotherDismiss() {
        WaitingSource crew = new FixedSource(crewStopped("crew-1", NOW.minusSeconds(60)));
        WaitingSource other = new FixedSource(crewStopped("crew-2", NOW.minusSeconds(30)));
        list = listOf(crew);
        list.dismiss(list.snapshot().items().getFirst().key());

        list = listOf(new BrokenSource(), other);
        list.dismiss(list.snapshot().items().getFirst().key());

        list = listOf(crew, other);
        assertEquals(0, list.snapshot().total());
    }

    @Test
    void aDismissalIsForgottenOnceItsItemIsGone() {
        list = listOf(new FixedSource(crewStopped("crew-1", NOW.minusSeconds(60))));
        String gone = list.snapshot().items().getFirst().key();
        list.dismiss(gone);

        list = listOf(new FixedSource(crewStopped("crew-2", NOW.minusSeconds(30))));
        list.dismiss(list.snapshot().items().getFirst().key());

        assertFalse(new WaitingDismissals(root.resolve("waiting")).contains(gone));
    }

    @Test
    void aSpendingLimitThatStopsBackgroundWorkAppearsUntilItLifts() {
        when(spending.status()).thenReturn(stoppedSpend());

        WaitingEntry item = list.snapshot().items().getFirst();
        assertEquals(WaitingKind.SPENDING_LIMIT, item.kind());
        assertFalse(item.dismissible());

        when(spending.status()).thenReturn(idleSpend());
        assertEquals(0, list.snapshot().total());
    }

    @Test
    void newestItemsComeFirstAndTheRealCountIsKept() {
        store.create(heldAt("cccccccccccccccccccccccccccccccc", NOW.minusSeconds(30)));
        store.create(heldAt("dddddddddddddddddddddddddddddddd", NOW.minusSeconds(10)));

        WaitingSnapshot waiting = list.snapshot();
        assertEquals(2, waiting.total());
        assertEquals("dddddddddddddddddddddddddddddddd", waiting.items().getFirst().id());
        assertEquals("cccccccccccccccccccccccccccccccc", waiting.items().getLast().id());
    }

    private WaitingList listOf(WaitingSource... sources) {
        ChildEnvironment environment = mock(ChildEnvironment.class);
        when(environment.configuredSecrets()).thenReturn(Map.of());
        return new WaitingList(List.of(sources), dismissed, new SecretRedactor(environment), CLOCK);
    }

    private static WaitingItem crewStopped(String id, Instant since) {
        return new WaitingItem(WaitingKind.CREW_STOPPED, id, since, "Example crew stopped",
                "/console/crews/" + id, List.of(), true);
    }

    private static TaskView task(String id, String text, TaskStatus status, boolean oneShot) {
        ScheduledTask scheduled = new ScheduledTask(id, "telegram:42", TaskDestination.CONVERSATION, text, "0 9 * * *",
                oneShot, NOW.minusSeconds(120), status);
        return new TaskView(scheduled, null);
    }

    private static ApprovalRequest held(String id, String tool, String arguments, String preview) {
        return new ApprovalRequest(id, tool, arguments, "hash", preview, "telegram:42", "telegram", "42",
                ApprovalStatus.PENDING, NOW.minusSeconds(20), NOW.plusSeconds(3600), null, null, null);
    }

    private static ApprovalRequest heldAt(String id, Instant created) {
        return new ApprovalRequest(id, "sendEmail", "{\"to\":\"owner@example.com\"}", "hash", "preview", "telegram:42",
                "telegram", "42", ApprovalStatus.PENDING, created, created.plusSeconds(3600), null, null, null);
    }

    private static ApprovalRequest review(String id) {
        return new ApprovalRequest(id, "sendEmail", "{\"to\":\"owner@example.com\"}", "hash", "preview", "telegram:42",
                "telegram", "42", ApprovalStatus.NEEDS_REVIEW, NOW.minusSeconds(90), NOW.plusSeconds(3600), null, null,
                null);
    }

    private static SpendStatus idleSpend() {
        SpendStatus.Period day = new SpendStatus.Period(BigDecimal.ZERO, null, null,
                ZonedDateTime.ofInstant(NOW, ZoneOffset.UTC).plusDays(1));
        return new SpendStatus(true, "USD", "block", "configuration", false, false, true, day, day);
    }

    private static SpendStatus stoppedSpend() {
        SpendStatus.Period day = new SpendStatus.Period(BigDecimal.TEN, BigDecimal.ONE, 100,
                ZonedDateTime.ofInstant(NOW, ZoneOffset.UTC).plusDays(1));
        return new SpendStatus(true, "USD", "block", "configuration", true, false, true, day, day);
    }

    private record FixedSource(WaitingItem item) implements WaitingSource {
        @Override
        public List<WaitingItem> waiting() {
            return List.of(item);
        }
    }

    private static final class BrokenSource implements WaitingSource {
        @Override
        public List<WaitingItem> waiting() {
            throw new IllegalStateException("board unreadable");
        }
    }
}
