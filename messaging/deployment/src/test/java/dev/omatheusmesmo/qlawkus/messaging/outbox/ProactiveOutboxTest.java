package dev.omatheusmesmo.qlawkus.messaging.outbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryReport;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryStatus;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage.Card;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage.Text;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveOutbox.Rules;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Every test moves the clock by hand and runs the timer's work itself. */
class ProactiveOutboxTest {

    private static final Instant EVENING = Instant.parse("2027-01-10T23:00:00Z");
    private static final Instant MORNING = Instant.parse("2027-01-11T07:00:00Z");
    private static final DeliveryReport SENT = new DeliveryReport(DeliveryStatus.SENT, 1, 1, null, null);
    private static final DeliveryReport NO_NETWORK = new DeliveryReport(DeliveryStatus.FAILED, 0, 1, "ConnectException", null);
    private static final DeliveryReport FORBIDDEN = new DeliveryReport(DeliveryStatus.FAILED, 0, 1, "Forbidden", 403);

    @TempDir
    Path state;

    private final ProactiveDelivery delivery = mock(ProactiveDelivery.class);
    private final ScheduledExecutorService timer = mock(ScheduledExecutorService.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<ProactiveMessage> arrived = new ArrayList<>();
    private Function<ProactiveMessage, DeliveryReport> chat = message -> SENT;
    private Instant now = EVENING;

    private final Clock clock = new Clock() {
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
    };

    @BeforeEach
    void receive() {
        when(delivery.deliver(any())).thenAnswer(call -> {
            ProactiveMessage message = call.getArgument(0);
            DeliveryReport report = chat.apply(message);
            if (report.status() == DeliveryStatus.SENT) {
                arrived.add(message);
            }
            return report;
        });
    }

    @Test
    void whatCanWaitIsHeldInTheQuietHoursAndArrivesInOrderWhenTheyEnd() {
        ProactiveOutbox outbox = quietNights();

        outbox.submit(text(MessageOrigin.SCHEDULED_TASK, "first"));
        outbox.submit(text(MessageOrigin.ROUTINE, "second"));
        now = MORNING.minusSeconds(1);
        outbox.release();
        assertEquals(List.of(), texts());

        now = MORNING;
        outbox.release();
        assertEquals(List.of("\uD83D\uDD51 2027-01-10 23:00\n\nfirst", "\uD83D\uDD51 2027-01-10 23:00\n\nsecond"), texts());
        assertEquals(List.of(), files());
    }

    @Test
    void beforeTheQuietHoursEverythingGoesAtOnceAndUnchanged() {
        ProactiveOutbox outbox = quietNights();
        now = EVENING.minus(Duration.ofHours(2));

        outbox.submit(text(MessageOrigin.SCHEDULED_TASK, "early"));

        assertEquals(List.of("early"), texts());
    }

    @ParameterizedTest
    @EnumSource(value = MessageOrigin.class, names = { "CREW", "BACKGROUND_JOB", "SESSION_MESSAGE", "AUTH_NOTICE", "REPLY",
            "SECURITY" })
    void whatTheOwnerMayBeWaitingForIsNotHeldByTheQuietHours(MessageOrigin origin) {
        quietNights().submit(text(origin, "now"));

        assertEquals(List.of("now"), texts());
    }

    @Test
    void whatIsHeldSurvivesARestart() {
        UUID run = UUID.randomUUID();
        ProactiveMessage result = new ProactiveMessage(MessageOrigin.SCHEDULED_TASK, "discord", "42", "77",
                new Text("result"), "daily", run);
        MessageCard card = MessageCard.builder(CardKind.HEARTBEAT, CardState.NEEDS_YOU, "Look")
                .line(new UntrustedText("*disk*")).field(CardState.FAILED, "Disk", new OwnedText("full")).progress(1, 3)
                .action(new CardAction("Open", "open", "/open", CardTone.POSITIVE)).footer("bye").language("pt").build();
        ProactiveOutbox before = quietNights();
        before.submit(result);
        before.submit(ProactiveMessage.card(MessageOrigin.HEARTBEAT, "discord", "42", card));

        now = MORNING;
        quietNights().release();

        String mark = "\uD83D\uDD51 2027-01-10 23:00";
        MessageCard later = new MessageCard(card.kind(), card.state(), card.title(), card.lines(), card.fields(),
                card.progress(), card.actions(), Optional.of("bye - " + mark), card.language());
        assertEquals(List.of(
                new ProactiveMessage(MessageOrigin.SCHEDULED_TASK, "discord", "42", "77", new Text(mark + "\n\nresult"),
                        "daily", run),
                ProactiveMessage.card(MessageOrigin.HEARTBEAT, "discord", "42", later)), arrived);
        verify(delivery).record(result, Stage.DELIVERY_HELD, null);
        verify(delivery).record(result, SENT);
    }

    @Test
    void aFileThatCannotBeReadIsSetAsideAndTheOthersStillArrive() throws IOException {
        ProactiveOutbox before = quietNights();
        before.submit(text(MessageOrigin.ROUTINE, "good"));
        Files.writeString(held().resolve("000000000000000-000000.json"), "{\"heldAt\":");

        now = MORNING;
        quietNights().release();

        assertEquals(1, arrived.size());
        assertEquals(List.of("000000000000000-000000.json.bad"), files());
    }

    @Test
    void twoHundredMessagesInAMinuteDeliverTheLimitAndOneNotice() {
        ProactiveOutbox outbox = limited(20);

        for (int i = 0; i < 200; i++) {
            outbox.submit(new ProactiveMessage(MessageOrigin.SCHEDULED_TASK, "discord", "42", null, new Text("n" + i), "loop",
                    null));
            now = now.plusMillis(300);
            outbox.release();
        }
        now = now.plusSeconds(60);
        outbox.release();
        outbox.release();

        assertEquals(21, arrived.size());
        MessageCard notice = ((Card) arrived.getLast().content()).card();
        assertEquals("50 messages wait and 130 were dropped. They go out as places get free. The limit is 20 messages in 60 "
                + "minutes.", notice.lines().getFirst().value());
        assertEquals(List.of("scheduled-task 180", "loop"),
                notice.fields().stream().map(field -> field.value().value()).toList());
        assertEquals(50, files().size());
        assertEquals(130, meters.get(AgentMeters.MESSAGES_HELD).tag("origin", "scheduled-task").tag("outcome", "dropped")
                .counter().count());
    }

    @Test
    void theNextPeriodTakesUpWhatWaitsAndThenTheLimitIsFreeAgain() {
        ProactiveOutbox outbox = limited(2);
        IntStream.range(0, 3).forEach(i -> outbox.submit(text(MessageOrigin.CREW, "n" + i)));
        assertEquals(List.of("n0", "n1"), texts());

        now = EVENING.plus(Duration.ofHours(1));
        outbox.release();
        outbox.submit(text(MessageOrigin.CREW, "n3"));

        assertEquals(List.of("n0", "n1", "\uD83D\uDD51 2027-01-10 23:00\n\nn2", "n3"), textsOnly());
    }

    @Test
    void aNewMessageDoesNotOvertakeOneThatWaitsForAPlace() {
        ProactiveOutbox outbox = limited(1);
        outbox.submit(text(MessageOrigin.CREW, "sent"));
        outbox.submit(text(MessageOrigin.CREW, "waits"));

        now = EVENING.plus(Duration.ofHours(1));
        outbox.submit(text(MessageOrigin.CREW, "late"));

        assertEquals(List.of("sent"), texts());
        assertEquals(2, outbox.status().held());
    }

    @Test
    void repliesAndAlarmsNeitherCountNorWait() {
        ProactiveOutbox outbox = limited(1);
        outbox.submit(text(MessageOrigin.REPLY, "reply"));
        outbox.submit(text(MessageOrigin.CREW, "counted"));
        outbox.submit(text(MessageOrigin.SECURITY, "alarm"));
        outbox.submit(text(MessageOrigin.REPLY, "another"));

        assertEquals(List.of("reply", "counted", "alarm", "another"), texts());
    }

    @Test
    void everyChatHasItsOwnLimit() {
        ProactiveOutbox outbox = limited(1);
        outbox.submit(text(MessageOrigin.CREW, "here"));
        outbox.submit(new ProactiveMessage(MessageOrigin.CREW, "telegram", "42", null, new Text("there"), null, null));

        assertEquals(List.of("here", "there"), texts());
    }

    @Test
    void aFloodPushesOutItselfAndNotTheOtherMessages() {
        ProactiveOutbox outbox = outbox(Optional.of(new QuietHours(EVENING.atZone(ZoneOffset.UTC).toLocalTime(),
                MORNING.atZone(ZoneOffset.UTC).toLocalTime(), ZoneOffset.UTC)), 20, 3);
        outbox.submit(text(MessageOrigin.HEARTBEAT, "alert"));
        IntStream.range(0, 5).forEach(i -> outbox.submit(text(MessageOrigin.ROUTINE, "n" + i)));

        assertEquals(Map.of("heartbeat", 1L, "routine", 2L), outbox.status().origins());

        now = MORNING;
        IntStream.range(0, 4).forEach(i -> outbox.release());
        assertEquals(List.of("alert", "n3", "n4"), textsOnly().stream()
                .map(text -> text.lines().toList().getLast()).toList());
    }

    @Test
    void aMessageThatMeetsNoNetworkStaysAndIsTriedAgain() {
        ProactiveOutbox outbox = quietNights();
        AtomicInteger tries = new AtomicInteger();
        chat = message -> tries.incrementAndGet() == 1 ? NO_NETWORK : SENT;
        outbox.submit(text(MessageOrigin.ROUTINE, "patient"));

        now = MORNING;
        outbox.release();
        outbox.release();
        assertEquals(1, tries.get());
        assertEquals(1, files().size());

        now = MORNING.plus(ProactiveOutbox.RETRY_DELAY);
        outbox.release();
        assertEquals(1, arrived.size());
        assertEquals(List.of(), files());
    }

    @Test
    void aFailedTryGivesItsPlaceInTheLimitBack() {
        ProactiveOutbox outbox = outbox(nights(), 1, 50);
        chat = message -> NO_NETWORK;
        outbox.submit(text(MessageOrigin.ROUTINE, "patient"));
        now = MORNING;
        outbox.release();

        chat = message -> SENT;
        outbox.submit(text(MessageOrigin.CREW, "crew"));

        assertEquals(List.of("crew"), texts());
    }

    @Test
    void aResultTheChatRefusesEndsWithANoticeAndNotWithMoreTries() {
        ProactiveOutbox outbox = quietNights();
        chat = message -> message.content() instanceof Text ? FORBIDDEN : SENT;
        outbox.submit(new ProactiveMessage(MessageOrigin.SCHEDULED_TASK, "discord", "42", null, new Text("result"), "daily",
                UUID.randomUUID()));

        now = MORNING;
        outbox.release();

        assertEquals(0, outbox.status().held());
        assertEquals("Task daily ran but its full reply could not be delivered.",
                ((Card) arrived.getFirst().content()).card().lines().getFirst().value());
    }

    @Test
    void theSenderIsToldOnceTheMessageIsSavedOrSentAndNotWhenItFailed() {
        AtomicInteger told = new AtomicInteger();
        quietNights().submit(text(MessageOrigin.ROUTINE, "saved"), told::incrementAndGet);
        assertEquals(1, told.get());

        limited(5).submit(text(MessageOrigin.CREW, "sent"), told::incrementAndGet);
        assertEquals(2, told.get());

        chat = message -> NO_NETWORK;
        limited(5).submit(text(MessageOrigin.CREW, "failed"), told::incrementAndGet);
        assertEquals(2, told.get());
    }

    @Test
    void theOwnerSeesWhatWaitsAndDiscardsIt() {
        ProactiveOutbox outbox = quietNights();
        outbox.submit(text(MessageOrigin.ROUTINE, "gone"));
        var status = outbox.status();
        assertEquals(Map.of("quiet-hours", 1L), status.reasons());
        assertEquals(MORNING, status.nextRelease());

        assertEquals(1, outbox.discard());

        now = MORNING;
        outbox.release();
        assertEquals(List.of(), texts());
        assertEquals(List.of(), files());
        assertNull(outbox.status().nextRelease());
    }

    @Test
    void theTimerIsSetForTheNextMessageAndLooksAtTheClockOnTheWay() {
        ProactiveOutbox outbox = quietNights();
        now = MORNING.minusSeconds(90);
        outbox.submit(text(MessageOrigin.ROUTINE, "soon"));
        now = EVENING;
        outbox.release();

        ArgumentCaptor<Long> waits = ArgumentCaptor.forClass(Long.class);
        verify(timer, atLeastOnce()).schedule(any(Runnable.class), waits.capture(), eq(TimeUnit.MILLISECONDS));
        assertEquals(List.of(90_001L, ProactiveOutbox.LONGEST_WAIT.toMillis()), waits.getAllValues());
    }

    @Test
    void onlyTheAgentsUserCanReadWhatWaits() throws IOException {
        quietNights().submit(text(MessageOrigin.ROUTINE, "private"));

        assertFalse(Files.getPosixFilePermissions(held()).stream()
                .anyMatch(permission -> permission.name().startsWith("GROUP") || permission.name().startsWith("OTHERS")));
        assertTrue(Files.isDirectory(held()));
    }

    private ProactiveOutbox quietNights() {
        return outbox(nights(), 20, 50);
    }

    private ProactiveOutbox limited(int limit) {
        return outbox(Optional.empty(), limit, 50);
    }

    private static Optional<QuietHours> nights() {
        return QuietHours.of(Optional.of("22:00"), Optional.of("07:00"), ZoneOffset.UTC);
    }

    private ProactiveOutbox outbox(Optional<QuietHours> quiet, int limit, int heldMax) {
        return new ProactiveOutbox(delivery, new HeldMessageFiles(held()),
                new Rules(quiet, limit, Duration.ofHours(1), heldMax, ZoneOffset.UTC), clock, timer, new AgentMeters(meters));
    }

    private Path held() {
        return state.resolve("held-messages");
    }

    private List<String> files() {
        if (!Files.isDirectory(held())) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(held())) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<String> texts() {
        return arrived.stream().map(message -> ((Text) message.content()).text()).toList();
    }

    private List<String> textsOnly() {
        return arrived.stream().filter(message -> message.content() instanceof Text)
                .map(message -> ((Text) message.content()).text()).toList();
    }

    private static ProactiveMessage text(MessageOrigin origin, String text) {
        return new ProactiveMessage(origin, "discord", "42", null, new Text(text), null, null);
    }
}
