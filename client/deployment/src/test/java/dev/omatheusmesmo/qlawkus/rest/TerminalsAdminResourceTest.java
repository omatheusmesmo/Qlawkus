package dev.omatheusmesmo.qlawkus.rest;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.GenericType;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.sse.OutboundSseEvent;
import jakarta.ws.rs.sse.Sse;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.dto.SessionInfo;
import dev.omatheusmesmo.qlawkus.dto.WatchedSessionOutput;
import dev.omatheusmesmo.qlawkus.tool.shell.PtySessionManager;
import io.smallrye.mutiny.helpers.test.AssertSubscriber;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class TerminalsAdminResourceTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void listDelegatesToSessionManager() {
        PtySessionManager sessions = mock(PtySessionManager.class);
        List<SessionInfo> expected = List.of(new SessionInfo("s1", "sleep 10", "running", 123L, List.of()));
        when(sessions.listSessions()).thenReturn(expected);

        TerminalsAdminResource resource = new TerminalsAdminResource(sessions, json);
        assertEquals(expected, resource.list());
    }

    @Test
    void unknownSessionReturnsNotFound() {
        PtySessionManager sessions = mock(PtySessionManager.class);
        when(sessions.watch("missing", 0)).thenThrow(new IllegalArgumentException("No PTY session with id: missing"));

        TerminalsAdminResource resource = new TerminalsAdminResource(sessions, json);
        WebApplicationException error = assertThrows(WebApplicationException.class,
                () -> resource.stream("missing", 0, fakeSse()));
        assertEquals(404, error.getResponse().getStatus());
    }

    @Test
    void streamEmitsOutputTruncatedAndCompletesWhenSessionExits() {
        PtySessionManager sessions = mock(PtySessionManager.class);
        when(sessions.watch("s1", 0)).thenReturn(new WatchedSessionOutput(List.of("first [redacted]"), 3, 2, "running"));
        when(sessions.watch("s1", 3)).thenReturn(new WatchedSessionOutput(List.of("second"), 4, 0, "running"));
        when(sessions.watch("s1", 4)).thenReturn(new WatchedSessionOutput(List.of("final"), 5, 0, "exited"));
        when(sessions.watch("s1", 5)).thenReturn(new WatchedSessionOutput(List.of("late"), 6, 0, "exited"));
        when(sessions.watch("s1", 6)).thenReturn(new WatchedSessionOutput(List.of(), 6, 0, "exited"));

        AssertSubscriber<OutboundSseEvent> subscriber = TerminalsAdminResource
                .stream(sessions, "s1", 0, Duration.ofMillis(10), fakeSse(), json)
                .subscribe().withSubscriber(AssertSubscriber.create(10));

        subscriber.awaitCompletion(Duration.ofSeconds(3));
        List<OutboundSseEvent> events = subscriber.getItems();

        assertEquals(List.of("truncated", "output", "output", "output", "output", "end"),
                events.stream().map(OutboundSseEvent::getName).toList());
        assertEquals(2, data(events.get(0)).get("droppedLines").asInt());
        assertEquals("first [redacted]", data(events.get(1)).get("lines").get(0).asString());
        assertEquals(3, data(events.get(1)).get("nextOffset").asInt());
        assertEquals("second", data(events.get(2)).get("lines").get(0).asString());
        assertEquals("final", data(events.get(3)).get("lines").get(0).asString());
        assertEquals("late", data(events.get(4)).get("lines").get(0).asString());
        assertEquals("exited", data(events.get(5)).get("status").asString());
    }

    @Test
    void streamEmitsGoneEndEventAndCompletesWhenSessionDisappears() {
        PtySessionManager sessions = mock(PtySessionManager.class);
        AtomicInteger calls = new AtomicInteger();
        when(sessions.watch("s2", 0)).thenAnswer(ignored -> {
            if (calls.incrementAndGet() == 1) {
                return new WatchedSessionOutput(List.of("hello"), 1, 0, "running");
            }
            throw new IllegalArgumentException("No PTY session with id: s2");
        });
        when(sessions.watch("s2", 1)).thenThrow(new IllegalArgumentException("No PTY session with id: s2"));

        AssertSubscriber<OutboundSseEvent> subscriber = TerminalsAdminResource
                .stream(sessions, "s2", 0, Duration.ofMillis(10), fakeSse(), json)
                .subscribe().withSubscriber(AssertSubscriber.create(10));

        subscriber.awaitCompletion(Duration.ofSeconds(3));
        List<OutboundSseEvent> events = subscriber.getItems();

        assertEquals(List.of("output", "end"), events.stream().map(OutboundSseEvent::getName).toList());
        assertEquals("gone", data(events.get(1)).get("status").asString());
    }

    @Test
    void streamStartsWithoutSendingAnythingOnEmptyIdleTicks() {
        PtySessionManager sessions = mock(PtySessionManager.class);
        AtomicInteger calls = new AtomicInteger();
        when(sessions.watch("s3", 0)).thenAnswer(ignored -> calls.incrementAndGet() < 3
                ? new WatchedSessionOutput(List.of(), 0, 0, "running")
                : new WatchedSessionOutput(List.of(), 0, 0, "closed"));

        AssertSubscriber<OutboundSseEvent> subscriber = TerminalsAdminResource
                .stream(sessions, "s3", 0, Duration.ofMillis(10), fakeSse(), json)
                .subscribe().withSubscriber(AssertSubscriber.create(10));

        subscriber.awaitCompletion(Duration.ofSeconds(3));
        List<OutboundSseEvent> events = subscriber.getItems();

        assertEquals(1, events.size());
        assertEquals("end", events.getFirst().getName());
        assertEquals("closed", data(events.getFirst()).get("status").asString());
        assertTrue(calls.get() >= 3);
    }

    @Test
    void aBrowserThatReadsSlowlyKeepsItsStream() {
        PtySessionManager sessions = mock(PtySessionManager.class);
        AtomicInteger calls = new AtomicInteger();
        when(sessions.watch(eq("s4"), anyInt())).thenAnswer(call -> {
            int next = calls.incrementAndGet();
            return next < 40
                    ? new WatchedSessionOutput(List.of("line " + next), next, 0, "running")
                    : new WatchedSessionOutput(List.of(), next, 0, "exited");
        });

        AssertSubscriber<OutboundSseEvent> subscriber = TerminalsAdminResource
                .stream(sessions, "s4", 0, Duration.ofMillis(1), fakeSse(), json)
                .subscribe().withSubscriber(AssertSubscriber.create(1));
        subscriber.awaitNextItem(Duration.ofSeconds(3));
        await().pollDelay(Duration.ofMillis(500)).until(() -> true);
        subscriber.assertNotTerminated().request(Long.MAX_VALUE);

        subscriber.awaitCompletion(Duration.ofSeconds(3));
        assertEquals("end", subscriber.getItems().getLast().getName());
    }

    private JsonNode data(OutboundSseEvent event) {
        return json.readTree((String) event.getData());
    }

    private static Sse fakeSse() {
        Sse sse = mock(Sse.class);
        when(sse.newEventBuilder()).thenAnswer(ignored -> new StubEventBuilder());
        return sse;
    }

    private static final class StubEventBuilder implements OutboundSseEvent.Builder {
        private String name;
        private Object data;

        @Override
        public OutboundSseEvent.Builder id(String id) {
            return this;
        }

        @Override
        public OutboundSseEvent.Builder name(String name) {
            this.name = name;
            return this;
        }

        @Override
        public OutboundSseEvent.Builder reconnectDelay(long milliseconds) {
            return this;
        }

        @Override
        public OutboundSseEvent.Builder mediaType(MediaType mediaType) {
            return this;
        }

        @Override
        public OutboundSseEvent.Builder comment(String comment) {
            return this;
        }

        @Override
        public OutboundSseEvent.Builder data(Class type, Object data) {
            this.data = data;
            return this;
        }

        @Override
        public OutboundSseEvent.Builder data(GenericType type, Object data) {
            this.data = data;
            return this;
        }

        @Override
        public OutboundSseEvent.Builder data(Object data) {
            this.data = data;
            return this;
        }

        @Override
        public OutboundSseEvent build() {
            OutboundSseEvent event = mock(OutboundSseEvent.class);
            when(event.getName()).thenReturn(name);
            when(event.getData()).thenReturn(data);
            return event;
        }
    }
}
