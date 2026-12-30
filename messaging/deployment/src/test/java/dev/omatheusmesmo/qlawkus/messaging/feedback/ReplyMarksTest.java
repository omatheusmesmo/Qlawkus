package dev.omatheusmesmo.qlawkus.messaging.feedback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedbacks;
import dev.omatheusmesmo.qlawkus.messaging.SentMessage;
import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.session.SessionTranscript;
import dev.omatheusmesmo.qlawkus.session.UnknownSessionException;
import dev.omatheusmesmo.qlawkus.skill.SkillUses;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

class ReplyMarksTest {

    private static final String SESSION = "qlawkus-shared";
    private static final String TURN = "00000000-0000-4000-8000-000000000001";
    private static final Instant NOW = Instant.parse("2026-12-30T12:00:00Z");

    @TempDir
    Path dir;

    private final Map<String, ReplyFeedback> saved = new HashMap<>();
    private final OwnerSessions sessions = mock(OwnerSessions.class);
    private final SessionTranscript transcript = mock(SessionTranscript.class);
    private ReplyFeedbacks feedbacks;
    private Path file;

    @BeforeEach
    void setUp() {
        FeedbackStore store = mock(FeedbackStore.class);
        when(store.find(anyString())).thenAnswer(call -> Optional.ofNullable(saved.get(call.<String> getArgument(0))));
        when(store.delete(anyString())).thenAnswer(call -> saved.remove(call.<String> getArgument(0)) != null);
        doAnswer(call -> {
            ReplyFeedback feedback = call.getArgument(0);
            saved.put(feedback.turnId(), feedback);
            return null;
        }).when(store).save(any());
        when(transcript.answeredTurn(SESSION, TURN)).thenReturn(List.of(UserMessage.from("hello")));
        SkillUses skills = mock(SkillUses.class);
        when(skills.loaded(any())).thenReturn(Set.of());
        SecretRedactor redactor = mock(SecretRedactor.class);
        when(redactor.redact(anyString())).thenAnswer(call -> call.getArgument(0));
        feedbacks = new ReplyFeedbacks(store, sessions, transcript, skills, redactor);
        file = dir.resolve("messaging/reply-marks.json");
    }

    @Test
    void aReactionToAnyPartOfTheReplyMarksTheTurnEvenAfterARestart() {
        marks(NOW).remember("telegram", List.of(sent("1"), sent("2"), sent("3")), SESSION, TURN);

        marks(NOW).apply(given("2", Rating.HELPFUL));

        assertEquals(Rating.HELPFUL, saved.get(TURN).rating());
        assertEquals(1, saved.size());
    }

    @Test
    void theSameMessageIdInAnotherChatOrChannelIsAnotherMessage() {
        ReplyMarks marks = marks(NOW);
        marks.remember("telegram", List.of(sent("1")), SESSION, TURN);

        marks.apply(new ReplyReaction("telegram", "43", "7", "1", Optional.of(Rating.HELPFUL), Optional.empty()));
        marks.apply(new ReplyReaction("slack", "42", "7", "1", Optional.of(Rating.HELPFUL), Optional.empty()));
        marks.apply(given("9", Rating.HELPFUL));

        assertTrue(saved.isEmpty());
    }

    @Test
    void aSecondThumbReplacesTheFirstAndTakingTheFirstAwayLateKeepsTheSecond() {
        ReplyMarks marks = marks(NOW);
        marks.remember("discord", List.of(sent("1")), SESSION, TURN);

        marks.apply(new ReplyReaction("discord", "42", "7", "1", Optional.of(Rating.HELPFUL), Optional.empty()));
        marks.apply(new ReplyReaction("discord", "42", "7", "1", Optional.of(Rating.NOT_HELPFUL), Optional.empty()));
        marks.apply(new ReplyReaction("discord", "42", "7", "1", Optional.empty(), Optional.of(Rating.HELPFUL)));
        assertEquals(Rating.NOT_HELPFUL, saved.get(TURN).rating());

        marks.apply(new ReplyReaction("discord", "42", "7", "1", Optional.empty(), Optional.of(Rating.NOT_HELPFUL)));
        assertTrue(saved.isEmpty());
    }

    @Test
    void aReactionTakenAwayWithoutSayingWhichTakesTheMarkAway() {
        ReplyMarks marks = marks(NOW);
        marks.remember("telegram", List.of(sent("1")), SESSION, TURN);
        marks.apply(given("1", Rating.HELPFUL));

        marks.apply(new ReplyReaction("telegram", "42", "7", "1", Optional.empty(), Optional.empty()));

        assertTrue(saved.isEmpty());
    }

    @Test
    void theNoteWrittenInTheConsoleStaysWhenAReactionChangesTheRating() {
        feedbacks.mark(SESSION, TURN, Rating.HELPFUL, "Short and right");
        ReplyMarks marks = marks(NOW);
        marks.remember("telegram", List.of(sent("1")), SESSION, TURN);

        marks.apply(given("1", Rating.NOT_HELPFUL));

        assertEquals(Rating.NOT_HELPFUL, saved.get(TURN).rating());
        assertEquals("Short and right", saved.get(TURN).note());
    }

    @Test
    void aReplyWhoseTurnOrConversationIsGoneIsLeftAlone() {
        ReplyMarks marks = marks(NOW);
        marks.remember("telegram", List.of(sent("1")), SESSION, TURN);
        when(transcript.answeredTurn(SESSION, TURN)).thenReturn(List.of());
        marks.apply(given("1", Rating.HELPFUL));

        doAnswer(call -> {
            throw new UnknownSessionException(SESSION);
        }).when(sessions).requireOpen(SESSION);
        marks.apply(given("1", Rating.HELPFUL));

        assertTrue(saved.isEmpty());
    }

    @Test
    void onlyTheNewestMessagesAndOnlyForAWhileAreKept() {
        ReplyMarks marks = marks(NOW);
        marks.remember("telegram", IntStream.rangeClosed(0, ReplyMarks.MAX_MESSAGES)
                .mapToObj(id -> sent("m" + id)).toList(), SESSION, TURN);

        marks.apply(given("m0", Rating.HELPFUL));
        assertTrue(saved.isEmpty());
        marks.apply(given("m1", Rating.HELPFUL));
        assertEquals(1, saved.size());

        saved.clear();
        marks(NOW.plus(ReplyMarks.MAX_AGE).plusSeconds(1)).apply(given("m1", Rating.HELPFUL));
        assertTrue(saved.isEmpty());
    }

    @Test
    void theFileHoldsIdsOnlyAndADamagedOneIsStartedAgain() throws IOException {
        marks(NOW).remember("telegram", List.of(sent("1")), SESSION, TURN);
        assertFalse(Files.readString(file).contains("hello"));

        Files.writeString(file, "{ not json");
        ReplyMarks marks = marks(NOW);
        marks.apply(given("1", Rating.HELPFUL));
        assertTrue(saved.isEmpty());

        marks.remember("telegram", List.of(sent("1")), SESSION, TURN);
        marks(NOW.plus(Duration.ofDays(1))).apply(given("1", Rating.HELPFUL));
        assertEquals(1, saved.size());
    }

    @Test
    void aFileThatCannotBeWrittenDoesNotFailTheDeliveredReply() throws IOException {
        Files.writeString(dir.resolve("messaging"), "a file where the directory should be");
        ReplyMarks marks = marks(NOW);

        marks.remember("telegram", List.of(sent("1")), SESSION, TURN);
        marks.apply(given("1", Rating.HELPFUL));

        assertEquals(1, saved.size());
    }

    @ParameterizedTest
    @ValueSource(strings = { "\uD83D\uDC4D", "\uD83D\uDC4D\uD83C\uDFFF", "\uD83D\uDC4D\uFE0F", "+1", "thumbsup",
            "+1::skin-tone-2" })
    void everyFormOfTheThumbUpIsHelpful(String emoji) {
        assertEquals(Optional.of(Rating.HELPFUL), ReplyReaction.ratingOf(emoji));
    }

    private ReplyMarks marks(Instant now) {
        return new ReplyMarks(feedbacks, file, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static SentMessage sent(String id) {
        return new SentMessage("42", id);
    }

    private static ReplyReaction given(String messageId, Rating rating) {
        return new ReplyReaction("telegram", "42", "7", messageId, Optional.of(rating), Optional.empty());
    }
}
