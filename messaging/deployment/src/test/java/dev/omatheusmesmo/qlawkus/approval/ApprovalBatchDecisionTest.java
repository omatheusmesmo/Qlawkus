package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import jakarta.enterprise.event.Event;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalBatches;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCommands;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;

class ApprovalBatchDecisionTest {

    @Test
    @SuppressWarnings("unchecked")
    void twoDeniedCardsInOneConversationResumeOnceEachEvenWhenEventsAreDelayed(@TempDir Path root) {
        CdiApprovalNotifier notifier = new CdiApprovalNotifier();
        notifier.changedEvent = mock(Event.class);
        notifier.outcomeEvent = mock(Event.class);
        var store = new FileApprovalStore(root, 100);
        var service = new ApprovalService(store, mock(ApprovalConfig.class), name -> Optional.empty(), notifier,
                text -> text, Runnable::run, new AgentDeliveryContext(), AgentMeters.disabled(), Clock.systemUTC(),
                List.of(), tool -> PermissionLevel.ASK);
        var batches = new ApprovalBatches();
        var commands = new ApprovalCommands(service, batches);
        Instant now = Instant.now();
        for (int start : List.of(1, 9)) {
            List<String> ids = IntStream.range(start, start + 8).mapToObj(i -> "%032x".formatted(i)).toList();
            for (String id : ids) {
                store.create(new ApprovalRequest(id, "check", "{}", "binding", "preview", "example", "telegram",
                        "42", ApprovalStatus.PENDING, now, now.plusSeconds(3600), null, null, null));
            }
            batches.register(ids.getFirst(), ids);
            var command = MessagingMessage.text("telegram", "42", "owner", "/deny batch " + ids.getFirst());
            assertEquals("Denied 8 requests.", commands.handle(command, message -> true));
            assertTrue(commands.handle(command, message -> true).startsWith("Denied 0 of 8 requests."));
        }

        assertTrue(store.list().stream().allMatch(r -> r.status() == ApprovalStatus.DENIED));
        verify(notifier.changedEvent, times(16)).fireAsync(any());
        var outcomes = ArgumentCaptor.forClass(ApprovalOutcomeEvent.class);
        verify(notifier.outcomeEvent, times(2)).fireAsync(outcomes.capture());
        assertTrue(outcomes.getAllValues().stream().allMatch(event -> event.batch().size() == 8));
        store.create(new ApprovalRequest("f".repeat(32), "unrelated", "{}", "binding", "preview", "example",
                "telegram", "42", ApprovalStatus.EXECUTING, now, now.plusSeconds(3600), now, "owner", null));
        var listener = new ApprovalResumeListener();
        listener.approvals = service;
        listener.agentRunner = mock(AgentRunner.class);
        listener.deliveryContext = new AgentDeliveryContext();
        outcomes.getAllValues().reversed().forEach(listener::resume);
        verify(listener.agentRunner, times(2)).chat(any(), any());
    }
}
