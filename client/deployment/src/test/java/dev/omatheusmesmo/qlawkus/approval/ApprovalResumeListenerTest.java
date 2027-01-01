package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;

/**
 * Runs the whole path from a decision to the resumed turn without a container: the service decides, its
 * notifier hands the outcome to the listener, and the listener asks the agent to continue in the chat
 * the request came from. Only the model call itself is a mock.
 */
class ApprovalResumeListenerTest {

    private static final Instant START = Instant.parse("2026-11-20T10:00:00Z");
    private static final String ARGS = "{\"to\":\"ana@example.com\"}";
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("telegram:42", "telegram",
            "42");

    @TempDir
    Path root;

    private FileApprovalStore store;
    private AgentRunner agent;
    private Event<WorkflowResultReadyEvent> results;
    private AgentDeliveryContext delivery;
    private ApprovalResumeListener listener;
    private Instance<CrewOutcomeSink> sinks;
    private List<String> toolCalls;
    private List<String> deliveredDuringTurn;
    private List<String> threadsDuringTurn;
    private List<ApprovalRequest> decided;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        store = new FileApprovalStore(root, 100);
        agent = mock(AgentRunner.class);
        results = mock(Event.class);
        delivery = new AgentDeliveryContext();
        toolCalls = new ArrayList<>();
        deliveredDuringTurn = new ArrayList<>();
        threadsDuringTurn = new ArrayList<>();
        decided = new ArrayList<>();
        sinks = mock(Instance.class);
        CrewOutcomeSink board = decided::add;
        when(sinks.iterator()).thenAnswer(call -> List.of(board).iterator());
        listener = listener(null);
        when(agent.chat(any(), any())).thenAnswer(call -> {
            deliveredDuringTurn.add(delivery.providerId() + ":" + delivery.chatId());
            threadsDuringTurn.add(String.valueOf(delivery.threadId()));
            return "Sent it, and Ana has it.";
        });
    }

    private ApprovalResumeListener listener(ApprovalService approvals) {
        return new ApprovalResumeListener(agent, delivery, results, sinks, approvals, new ConversationTurnGate());
    }

    @Test
    void anApprovedRequestResumesTheOriginalConversationExactlyOnceWithTheOutcome() {
        ApprovalService service = service();
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        service.approve(id, "owner");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent, times(1)).chat(eq("telegram:42"), prompt.capture());
        assertTrue(prompt.getValue().contains("EXECUTED"), prompt.getValue());
        assertTrue(prompt.getValue().contains(id), prompt.getValue());
        assertEquals(List.of("telegram:42"), deliveredDuringTurn);
        assertFalse(delivery.hasDeliveryInfo(), "the resumed turn must not leave its delivery context behind");
        ArgumentCaptor<WorkflowResultReadyEvent> reply = ArgumentCaptor.forClass(WorkflowResultReadyEvent.class);
        verify(results, times(1)).fireAsync(reply.capture());
        assertEquals("telegram", reply.getValue().providerId());
        assertEquals("42", reply.getValue().chatId());
        assertEquals("Sent it, and Ana has it.", reply.getValue().response());
    }

    @Test
    void aRequestRaisedInAThreadResumesInThatThreadAndAnswersThere() {
        ApprovalService service = service();
        service.requestApproval("sendEmail", ARGS, "discord:42",
                new AgentDeliveryContext.Snapshot("discord:42", "discord", "42", null, false, "777"));
        String id = store.list().get(0).id();

        service.approve(id, "owner");

        assertEquals(List.of("777"), threadsDuringTurn);
        ArgumentCaptor<WorkflowResultReadyEvent> reply = ArgumentCaptor.forClass(WorkflowResultReadyEvent.class);
        verify(results, times(1)).fireAsync(reply.capture());
        assertEquals("42", reply.getValue().chatId());
        assertEquals("777", reply.getValue().threadId());
    }

    @Test
    void aDeniedRequestResumesTheConversationSoTheAgentCanReportIt() {
        ApprovalService service = service();
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        service.deny(id, "owner");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent, times(1)).chat(eq("telegram:42"), prompt.capture());
        assertTrue(prompt.getValue().contains("did not run"), prompt.getValue());
        assertTrue(toolCalls.isEmpty());
    }

    @Test
    void aDuplicateApprovalNeverResumesTheConversationASecondTime() {
        ApprovalService service = service();
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        String id = store.list().get(0).id();

        service.approve(id, "owner");
        service.approve(id, "owner");

        verify(agent, times(1)).chat(any(), any());
        assertEquals(1, toolCalls.size());
    }

    @Test
    void aCallInterruptedByARestartIsReportedForReviewNeverReplayedNorResumed() {
        store.create(new ApprovalRequest("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "sendEmail",
                ApprovalBinding.canonicalArguments(ARGS),
                ApprovalBinding.hash("sendEmail", ApprovalBinding.canonicalArguments(ARGS)),
                "sendEmail " + ARGS, "telegram:42", "telegram", "42", ApprovalStatus.EXECUTING, START,
                START.plus(Duration.ofHours(24)), START, "owner", "running"));

        ApprovalService restarted = service();

        assertEquals(ApprovalStatus.NEEDS_REVIEW, store.find("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
                .orElseThrow().status());
        assertTrue(toolCalls.isEmpty(), "an interrupted call is never run again");
        verify(agent, never()).chat(any(), any());
        assertEquals(ApprovalStatus.NEEDS_REVIEW, restarted.find("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
                .orElseThrow().status());
    }

    @Test
    void aRequestThatCameFromNoChatResumesNothing() {
        ApprovalService service = service();
        service.requestApproval("sendEmail", ARGS, null, new AgentDeliveryContext.Snapshot(null, null, null));
        String id = store.list().get(0).id();

        service.approve(id, "owner");

        verify(agent, never()).chat(any(), any());
        assertEquals(1, toolCalls.size(), "the approved call still runs");
    }

    @Test
    void aCrewWorkersDecisionIsReportedToTheChatWithoutAModelTurn() {
        ApprovalService service = service();
        String worker = "qlawkus-crew-0123456789abcdef-research";
        service.requestApproval("sendEmail", ARGS, worker,
                new AgentDeliveryContext.Snapshot(worker, "telegram", "42"));
        String id = store.list().get(0).id();

        service.approve(id, "owner");

        verify(agent, never()).chat(any(), any());
        ArgumentCaptor<WorkflowResultReadyEvent> notice = ArgumentCaptor.forClass(WorkflowResultReadyEvent.class);
        verify(results, times(1)).fireAsync(notice.capture());
        assertEquals("42", notice.getValue().chatId());
        assertTrue(notice.getValue().response().contains(id), notice.getValue().response());
        assertTrue(notice.getValue().response().contains("EXECUTED"), notice.getValue().response());
    }

    @Test
    void aCrewWorkersDecisionIsHandedToTheBoardEvenWhenTheCrewHasNoChat() {
        ApprovalService service = service();
        String worker = "qlawkus-crew-0123456789abcdef-research";
        service.requestApproval("sendEmail", ARGS, worker, new AgentDeliveryContext.Snapshot(worker, null, null));
        String id = store.list().get(0).id();

        service.approve(id, "owner");

        assertEquals(1, decided.size());
        assertEquals(id, decided.get(0).id());
        assertEquals(ApprovalStatus.EXECUTED, decided.get(0).status());
        verify(results, never()).fireAsync(any());
    }

    @Test
    void anOwnerChatDecisionIsNeverHandedToTheBoard() {
        ApprovalService service = service();
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        service.approve(store.list().get(0).id(), "owner");

        assertTrue(decided.isEmpty());
    }

    @Test
    void theResumedTurnIsToldWhichOtherCallsAreStillPendingAndAResubmissionJoinsThem() {
        ApprovalService service = service();
        String otherArgs = "{\"to\":\"bo@example.com\"}";
        String thirdArgs = "{\"to\":\"caio@example.com\"}";
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        service.requestApproval("sendEmail", otherArgs, "telegram:42", ORIGIN);
        service.requestApproval("sendEmail", thirdArgs, "telegram:42", ORIGIN);
        String approvedId = idOf(ApprovalBinding.canonicalArguments(ARGS));
        String pendingId = idOf(ApprovalBinding.canonicalArguments(otherArgs));
        String deniedId = idOf(ApprovalBinding.canonicalArguments(thirdArgs));
        service.deny(deniedId, "owner");

        service.approve(approvedId, "owner");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent, times(2)).chat(eq("telegram:42"), prompt.capture());
        assertTrue(prompt.getValue().contains(pendingId), prompt.getValue());
        assertTrue(prompt.getValue().contains("PENDING"), prompt.getValue());
        assertTrue(prompt.getValue().contains(deniedId), prompt.getValue());
        assertTrue(prompt.getValue().contains("DENIED"), prompt.getValue());

        String resubmitted = service.requestApproval("sendEmail", otherArgs, "telegram:42", ORIGIN);

        assertTrue(resubmitted.contains(pendingId), resubmitted);
        assertEquals(3, store.list().size(), "the resumed turn must not open a second request for the other call");
    }

    private static ApprovalRequest request(String id, ApprovalStatus status, String summary) {
        return new ApprovalRequest(id, "sendEmail", "{}", "hash" + id, "send", "telegram:42", "telegram", "42", status,
                START, START.plus(Duration.ofHours(24)), null, null, summary);
    }

    @Test
    void aCallDecidedWhileTheOthersOfItsGroupStillRunLeavesTheResumeToTheLastOne() {
        String first = "0123456789abcdef0123456789abcdef";
        String second = "fedcba9876543210fedcba9876543210";
        ApprovalService approvals = mock(ApprovalService.class);
        when(approvals.list()).thenReturn(List.of(request(first, ApprovalStatus.EXECUTED, "sent to Ana"),
                request(second, ApprovalStatus.EXECUTING, "running")));
        listener = listener(approvals);

        listener.resume(request(first, ApprovalStatus.EXECUTED, "sent to Ana"));

        verify(agent, never()).chat(any(), any());
    }

    @Test
    void theLastCallOfAGroupResumesOnceAndCarriesTheResultOfTheOnesThatFinishedBefore() {
        String first = "0123456789abcdef0123456789abcdef";
        String second = "fedcba9876543210fedcba9876543210";
        ApprovalService approvals = mock(ApprovalService.class);
        when(approvals.list()).thenReturn(List.of(request(first, ApprovalStatus.EXECUTED, "sent to Ana"),
                request(second, ApprovalStatus.EXECUTED, "sent to Bo")));
        listener = listener(approvals);

        listener.resume(request(second, ApprovalStatus.EXECUTED, "sent to Bo"));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent, times(1)).chat(eq("telegram:42"), prompt.capture());
        assertTrue(prompt.getValue().contains("sent to Bo"), prompt.getValue());
        assertTrue(prompt.getValue().contains("sent to Ana"), prompt.getValue());
    }

    private String idOf(String canonicalArguments) {
        return store.list().stream()
                .filter(request -> request.arguments().equals(canonicalArguments))
                .findFirst()
                .orElseThrow()
                .id();
    }

    private ApprovalService service() {
        ApprovalNotifier notifier = new ApprovalNotifier() {
            @Override
            public void notifyOrigin(ApprovalRequest request, String text) {
            }

            @Override
            public void prompt(ApprovalRequest request, MessageCard card) {
            }

            @Override
            public void decided(ApprovalRequest request) {
                listener.resume(request);
            }
        };
        ApprovedToolExecutors tools = name -> Optional.of(new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                toolCalls.add(request.name());
                return "sent";
            }
        });
        ApprovalService created = new ApprovalService(store, new FixedConfig(), tools, notifier, text -> text,
                Runnable::run, new AgentDeliveryContext(), AgentMeters.disabled(), Clock.fixed(START,
                        ZoneOffset.UTC),
                List.of(), tool -> PermissionLevel.ALLOW);
        created.recover();
        listener = listener(created);
        return created;
    }

    private static final class FixedConfig implements ApprovalConfig {

        @Override
        public Optional<List<String>> tools() {
            return Optional.of(List.of("sendEmail"));
        }

        @Override
        public Duration expiry() {
            return Duration.ofHours(24);
        }

        @Override
        public int maxPending() {
            return 5;
        }

        @Override
        public int previewMaxChars() {
            return 200;
        }

        @Override
        public boolean holdUnseenAddresses() {
            return true;
        }

        @Override
        public Duration grantDuration() {
            return Duration.ofHours(1);
        }

        @Override
        public Duration grantMax() {
            return Duration.ofHours(8);
        }
    }
}
