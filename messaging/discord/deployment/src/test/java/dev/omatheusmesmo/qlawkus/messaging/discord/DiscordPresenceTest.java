package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.approval.ApprovalBatchPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalOutcomeEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.messaging.discord.DiscordPresence.Status;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.presence.ClientActivity;
import discord4j.core.object.presence.ClientPresence;
import discord4j.discordjson.json.gateway.StatusUpdate;
import reactor.core.publisher.Mono;

class DiscordPresenceTest {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    private final AtomicReference<Instant> now = new AtomicReference<>(T0);
    private final List<Runnable> scheduled = new ArrayList<>();
    private final List<Duration> delays = new ArrayList<>();
    private GatewayDiscordClient gateway;
    private DiscordPresence presence;

    @BeforeEach
    void setUp() {
        gateway = Mockito.mock(GatewayDiscordClient.class);
        when(gateway.updatePresence(any())).thenReturn(Mono.empty());
        presence = new DiscordPresence(now::get, (task, delay) -> {
            scheduled.add(task);
            delays.add(delay);
        });
    }

    @Test
    void theStatusUsesFixedWordsAndCrewProgressOutranksWorking() {
        assertEquals(Status.IDLE, DiscordPresence.statusOf(0, 0, 0, 0));
        assertEquals(Status.WORKING, DiscordPresence.statusOf(0, 1, 0, 0));
        assertEquals(Status.RUNNING_CREW, DiscordPresence.statusOf(0, 0, 2, 4));
        assertEquals(Status.WAITING_ON_YOU, DiscordPresence.statusOf(1, 0, 2, 4));
        assertEquals("Idle", Status.IDLE.label(0, 0));
        assertEquals("Working", Status.WORKING.label(0, 0));
        assertEquals("Running crew 2/4", Status.RUNNING_CREW.label(2, 4));
        assertEquals("Waiting on you", Status.WAITING_ON_YOU.label(0, 0));
    }

    @Test
    void attachingPublishesIdleAtOnce() {
        presence.attach(gateway);

        assertEquals(List.of(statusFor("Idle")), published());
    }

    @Test
    void aChangeInsideTheFifteenSecondWindowWaitsForOneTrailingUpdate() {
        presence.attach(gateway);
        now.set(T0.plusSeconds(1));
        presence.turnStarted();
        now.set(T0.plusSeconds(2));
        presence.approvalPending("req-1");

        assertEquals(List.of(statusFor("Idle")), published());
        assertEquals(1, scheduled.size());
        assertEquals(Duration.ofSeconds(14), delays.getFirst());

        now.set(T0.plusSeconds(15));
        scheduled.getFirst().run();

        assertEquals(List.of(statusFor("Idle"), statusFor("Waiting on you")), published());
    }

    @Test
    void aChangeAfterTheWindowIsPublishedAtOnce() {
        presence.attach(gateway);
        now.set(T0.plusSeconds(20));

        presence.turnStarted();

        assertEquals(List.of(statusFor("Idle"), statusFor("Working")), published());
        assertTrue(scheduled.isEmpty());
    }

    @Test
    void changesThatEndWhereTheyStartedAreNotPublishedAgain() {
        presence.attach(gateway);
        now.set(T0.plusSeconds(1));
        presence.turnStarted();
        presence.turnFinished();

        now.set(T0.plusSeconds(15));
        scheduled.getFirst().run();

        assertEquals(List.of(statusFor("Idle")), published());
    }

    @Test
    void theStatusReturnsToIdleOnceAPendingApprovalIsDecided() {
        presence.attach(gateway);
        now.set(T0.plusSeconds(20));
        presence.approvalPending("req-1");
        now.set(T0.plusSeconds(21));
        presence.approvalDecided("req-1");

        now.set(T0.plusSeconds(35));
        scheduled.getFirst().run();

        assertEquals(List.of(statusFor("Idle"), statusFor("Waiting on you"), statusFor("Idle")), published());
    }

    @Test
    void oneBatchOutcomeClearsOnlyTheRequestsDeniedTogether() {
        var requests = List.of("first", "second", "third").stream()
                .map(id -> new ApprovalRequest(id, "check", "{}", "binding", "preview", "example", "discord",
                        "chat", ApprovalStatus.PENDING, T0, T0.plusSeconds(3600), null, null, null))
                .toList();
        presence.onBatchPrompt(new ApprovalBatchPromptEvent("discord", "chat", requests, null, Optional.empty(),
                null, "en"));
        presence.attach(gateway);

        now.set(T0.plusSeconds(20));
        var denied = requests.subList(0, 2).stream()
                .map(r -> r.decide(ApprovalStatus.DENIED, now.get(), "owner")).toList();
        presence.onOutcome(new ApprovalOutcomeEvent(denied.getFirst(), denied));
        assertEquals(List.of(statusFor("Waiting on you")), published());

        now.set(T0.plusSeconds(40));
        presence.onOutcome(new ApprovalOutcomeEvent(requests.getLast().decide(ApprovalStatus.DENIED, now.get(), "owner")));
        assertEquals(List.of(statusFor("Waiting on you"), statusFor("Idle")), published());
    }

    @Test
    void withoutAGatewayNothingIsSentAndNothingIsScheduled() {
        presence.turnStarted();
        presence.turnFinished();

        assertTrue(scheduled.isEmpty());
        verify(gateway, never()).updatePresence(any());
    }

    @Test
    void severalRunningCrewsAggregateIntoOneProgressLine() {
        presence.attach(gateway);
        now.set(T0.plusSeconds(20));
        presence.crewProgress("crew-1", 1, 4);
        now.set(T0.plusSeconds(36));
        presence.crewProgress("crew-2", 2, 2);

        assertEquals(List.of(statusFor("Idle"), statusFor("Running crew 1/4"), statusFor("Running crew 3/6")),
                published());
    }

    @Test
    void aRunningCrewPublishesProgressInTheStatusLine() {
        presence.attach(gateway);
        now.set(T0.plusSeconds(20));
        presence.crewProgress("crew-1", 2, 4);

        assertEquals(List.of(statusFor("Idle"), statusFor("Running crew 2/4")), published());
    }

    @Test
    void reattachingPublishesTheCurrentStatusAfterADetach() {
        presence.attach(gateway);
        presence.detach();
        now.set(T0.plusSeconds(20));
        presence.turnStarted();
        verify(gateway, times(1)).updatePresence(any());

        presence.attach(gateway);

        assertEquals(List.of(statusFor("Idle"), statusFor("Working")), published());
    }

    private List<StatusUpdate> published() {
        var captor = ArgumentCaptor.forClass(ClientPresence.class);
        verify(gateway, Mockito.atLeast(0)).updatePresence(captor.capture());
        return captor.getAllValues().stream().map(ClientPresence::getStatusUpdate).toList();
    }

    private static StatusUpdate statusFor(String label) {
        return ClientPresence.online(ClientActivity.custom(label)).getStatusUpdate();
    }
}
