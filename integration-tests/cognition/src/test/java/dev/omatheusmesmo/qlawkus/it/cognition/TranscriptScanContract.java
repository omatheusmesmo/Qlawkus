package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.TranscriptScan;
import dev.omatheusmesmo.qlawkus.store.TranscriptScan.Message;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;

/** Past conversations are read in the same order and by the same range whichever store keeps them. */
abstract class TranscriptScanContract {

    WireMock wiremock;

    abstract FactStore store();

    abstract void clear();

    @BeforeEach
    void startEmpty() {
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        clear();
    }

    @Test
    void messagesComeInTheOrderTheyWereSaidWhateverTheWidthOfTheirDates() {
        said("AI: third", "2026-03-01T10:00:00.000002Z");
        said("USER: second", "2026-03-01T10:00:00.000001Z");
        said("USER: first", "2026-02-28T23:59:59Z");
        said("USER: fifth", "2026-03-02T00:00:00.500001Z");
        said("USER: fourth", "2026-03-02T00:00:00.5Z");
        store().store("Not a message", Map.of("source", "remember-tool", FactStore.STORED_AT, "2026-03-01T10:00:00Z"));

        assertEquals(List.of("USER: first", "USER: second", "AI: third", "USER: fourth", "USER: fifth"),
                texts(scan(null, null, true)));
        assertEquals(List.of("USER: fifth", "USER: fourth", "AI: third", "USER: second", "USER: first"),
                texts(scan(null, null, false)));
    }

    @Test
    void aRangeHasItsFirstInstantAndNotItsLast() {
        said("USER: at the start", "2026-03-01T00:00:00Z");
        said("USER: just after the start", "2026-03-01T00:00:00.000001Z");
        said("USER: just before the end", "2026-03-01T23:59:59.999999Z");
        said("USER: at the end", "2026-03-02T00:00:00.000000Z");
        said("USER: the day before", "2026-02-28T23:59:59.999999Z");

        assertEquals(List.of("USER: at the start", "USER: just after the start", "USER: just before the end"),
                texts(scan(Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-02T00:00:00Z"), true)));
        assertEquals(List.of("USER: the day before"), texts(scan(null, Instant.parse("2026-03-01T00:00:00Z"), true)));
        assertEquals(List.of("USER: at the end"), texts(scan(Instant.parse("2026-03-02T00:00:00Z"), null, true)));
    }

    @Test
    void aMessageWithoutADateComesLastAndIsInNoRange() {
        said("USER: dated", "2026-03-01T10:00:00Z");
        store().store("USER: undated", Map.of("source", "transcript", "createdAt", "unreadable"));
        store().store("USER: from a file", Map.of("source", "transcript", FactStore.STORED_AT, "soon", "createdAt",
                "2026-01-01T10:00:00Z"));

        List<Message> found = found(scan(null, null, false), 10);

        assertEquals(List.of("USER: dated", "USER: from a file", "USER: undated"), found.stream().map(Message::text).toList());
        assertEquals("", found.getLast().position().at());
        assertNull(found.getLast().session());
        assertEquals(List.of("USER: dated", "USER: from a file"),
                texts(scan(null, Instant.parse("2027-01-01T00:00:00Z"), false)));
    }

    @Test
    void aMessageCarriesItsConversationAndOriginAndOneConversationCanBeAskedFor() {
        store().store("AI: from a page", Map.of("source", "transcript", "memoryId", "task-1", "origin", "external",
                FactStore.STORED_AT, "2026-03-01T10:00:00Z"));
        said("USER: elsewhere", "2026-03-01T10:00:01Z");

        List<Message> found = found(new TranscriptScan(null, null, "task-1", false, null), 10);

        assertEquals(List.of("AI: from a page"), found.stream().map(Message::text).toList());
        assertEquals("task-1", found.getFirst().session());
        assertEquals("external", found.getFirst().origin());
        assertEquals("2026-03-01T10:00:00Z", found.getFirst().position().at());
    }

    @Test
    void aWalkGoesOnFromWhereAnotherStopped() {
        IntStream.rangeClosed(1, 5).forEach(i -> said("USER: note " + i, "2026-03-01T10:00:00Z"));
        said("USER: a moment later", "2026-03-01T10:00:00.5Z");
        said("USER: last", "2026-03-01T10:00:01Z");
        for (boolean oldestFirst : List.of(true, false)) {
            List<String> whole = texts(scan(null, null, oldestFirst));

            List<String> joined = new ArrayList<>();
            TranscriptScan.Position reached = null;
            for (List<Message> part = found(scan(null, null, oldestFirst), 2); !part.isEmpty(); part = found(
                    new TranscriptScan(null, null, null, oldestFirst, reached), 2)) {
                part.forEach(message -> joined.add(message.text()));
                reached = part.getLast().position();
            }

            assertEquals(7, whole.size());
            assertEquals(whole, joined);
        }
    }

    @Test
    void aMessageThatWasSplitForItsVectorsIsReadWholeAndOnce() {
        String text = "USER: " + "The building has two entrances and a garden. ".repeat(200).strip();
        said(text, "2026-03-01T10:00:00Z");

        assertEquals(List.of(text), texts(scan(null, null, false)));
    }

    static TranscriptScan scan(Instant from, Instant before, boolean oldestFirst) {
        return new TranscriptScan(from, before, null, oldestFirst, null);
    }

    List<String> texts(TranscriptScan scan) {
        return found(scan, Integer.MAX_VALUE).stream().map(Message::text).toList();
    }

    private List<Message> found(TranscriptScan scan, int most) {
        List<Message> found = new ArrayList<>();
        store().transcripts(scan, message -> {
            found.add(message);
            return found.size() < most;
        });
        return found;
    }

    void said(String text, String at) {
        store().store(text, new HashMap<>(
                Map.of("source", "transcript", "memoryId", "qlawkus-shared", FactStore.STORED_AT, at)));
    }
}
