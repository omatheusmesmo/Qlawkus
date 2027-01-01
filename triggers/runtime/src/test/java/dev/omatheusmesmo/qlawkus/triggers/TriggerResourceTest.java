package dev.omatheusmesmo.qlawkus.triggers;

import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.NAME;
import static dev.omatheusmesmo.qlawkus.triggers.TriggerFixture.SECRET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.triggers.TriggersConfig.NamedTrigger;

class TriggerResourceTest {

    private final AtomicReference<TriggerTurn.Request> seen = new AtomicReference<>();

    @Test
    void theRightCredentialIsAnsweredWith202AndTheRunId() throws IOException {
        TriggerResource resource = resource(TriggerFixture.trigger(SECRET, 16384, 6));

        Response response = resource.fire(NAME, "Bearer " + SECRET, null, null, null, stream("{\"ok\":true}"));

        assertEquals(202, response.getStatus());
        assertEquals(new TriggerAccepted(seen.get().runId()), response.getEntity());
    }

    @Test
    void aWrongCredentialAndAnUnknownNameAreBothAnsweredWith401() throws IOException {
        TriggerResource resource = resource(TriggerFixture.trigger(SECRET, 16384, 6));

        assertEquals(401, resource.fire(NAME, "Bearer other-secret", null, null, null, stream("{}")).getStatus());
        assertEquals(401, resource.fire("missing", "Bearer " + SECRET, null, null, null, stream("{}")).getStatus());
        assertNull(seen.get());
    }

    @Test
    void aBodyLargerThanTheLimitIsAnsweredWith413AfterReadingOneByteMore() throws IOException {
        TriggerResource resource = resource(TriggerFixture.trigger(SECRET, 20_000, 6));
        CountingStream body = new CountingStream("x".repeat(50_000));

        Response response = resource.fire(NAME, "Bearer " + SECRET, null, null, null, body);

        assertEquals(413, response.getStatus());
        assertEquals(20_001, body.bytesRead());
        assertNull(seen.get());
    }

    @Test
    void aLargeBodyIsReadToTheSameLengthForAKnownAndAnUnknownName() throws IOException {
        for (int limit : List.of(600, 20_000)) {
            TriggerResource resource = resource(TriggerFixture.trigger(SECRET, limit, 6));
            CountingStream known = new CountingStream("x".repeat(50_000));
            CountingStream unknown = new CountingStream("x".repeat(50_000));

            assertEquals(401, resource.fire(NAME, "Bearer other-secret", null, null, null, known).getStatus());
            assertEquals(401, resource.fire("missing", "Bearer other-secret", null, null, null, unknown).getStatus());

            assertEquals(known.bytesRead(), unknown.bytesRead());
        }
    }

    @Test
    void requestsPastThePerMinuteLimitAreAnsweredWith429() throws IOException {
        TriggerResource resource = resource(TriggerFixture.trigger(SECRET, 16384, 1));

        assertEquals(202, resource.fire(NAME, "Bearer " + SECRET, null, null, null, stream("{}")).getStatus());
        assertEquals(429, resource.fire(NAME, "Bearer " + SECRET, null, null, null, stream("{}")).getStatus());
    }

    @Test
    void aMissingOwnerChatIsAnsweredWith503() throws IOException {
        TriggerResource resource = resource(TriggerFixture.trigger(SECRET, 16384, 6),
                new TriggerFixture.Owners(null, Set.of()));

        assertEquals(503, resource.fire(NAME, "Bearer " + SECRET, null, null, null, stream("{}")).getStatus());
        assertNull(seen.get());
    }

    private TriggerResource resource(NamedTrigger trigger) {
        return new TriggerResource(TriggerFixture.ingress(trigger, AutonomyGate.OPEN, seen::set));
    }

    private TriggerResource resource(NamedTrigger trigger, OwnerChatDirectory owners) {
        return new TriggerResource(TriggerFixture.ingress(trigger, AutonomyGate.OPEN, owners, seen::set));
    }

    private static InputStream stream(String body) {
        return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
    }

    /** A body that remembers how much of it was read, so a limit on the read can be told from a limit on the answer. */
    private static final class CountingStream extends InputStream {

        private final byte[] bytes;
        private int position;
        private int read;

        private CountingStream(String body) {
            this.bytes = body.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public int read() {
            if (position == bytes.length) {
                return -1;
            }
            read++;
            return bytes[position++] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            if (position == bytes.length) {
                return -1;
            }
            int count = Math.min(length, bytes.length - position);
            System.arraycopy(bytes, position, buffer, offset, count);
            position += count;
            read += count;
            return count;
        }

        int bytesRead() {
            return read;
        }
    }
}
