package dev.omatheusmesmo.qlawkus.sandbox.egress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditEntry;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Outcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Status;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressHosts.Listed;

class EgressHostsTest {

    private record Settings(Mode mode, List<String> allow) implements EgressConfig {
    }

    private static final Actor OWNER = Actor.admin("owner");

    private static final Actor MODEL = Actor.model("conversation", "telegram");

    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("conversation", "telegram",
            "42");

    private static final Instant NOW = Instant.parse("2026-12-29T12:00:00Z");

    @TempDir
    Path directory;

    private final Gate gate = new Gate();

    private EgressHosts beforeTheStart(String... configured) {
        return new EgressHosts(new Settings(EgressConfig.Mode.AUTO, List.of(configured)), directory, 10, gate,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private EgressHosts afterARestart(String... configured) {
        EgressHosts restarted = beforeTheStart(configured);
        restarted.load();
        return restarted;
    }

    @Test
    void whatTheOwnerChangesHoldsAtOnceAndAfterARestart() {
        EgressHosts first = afterARestart("github.com", "PyPI.org");
        assertFalse(first.allows("docs.example.com", 443));

        assertEquals(Status.APPLIED, first.add(" *.Example.com ", OWNER).status());
        assertEquals(Status.APPLIED, first.remove("pypi.org", OWNER).status());

        for (EgressHosts now : List.of(first, afterARestart("github.com", "PyPI.org"))) {
            assertTrue(now.allows("docs.example.com", 443));
            assertFalse(now.allows("pypi.org", 443));
            assertEquals(List.of(new Listed("github.com", true), new Listed("*.example.com", false)), now.list());
        }
    }

    @Test
    void aConfiguredHostThatCameBackIsConfiguredAgain() {
        EgressHosts list = afterARestart("github.com");
        list.remove("github.com", OWNER);
        assertEquals(List.of(), list.list());

        list.add("github.com", OWNER);

        assertEquals(List.of(new Listed("github.com", true)), list.list());
        assertEquals(List.of(), afterARestart().list());
    }

    @Test
    void everyChangeIsRecordedWithWhoMadeIt() {
        EgressHosts list = afterARestart("github.com");
        list.add("example.com", OWNER);
        list.remove("github.com", OWNER);

        assertEquals(List.of(
                new PermissionAuditEntry(NOW, "owner", "rest", "host github.com", "allowed", "refused", null, null),
                new PermissionAuditEntry(NOW, "owner", "rest", "host example.com", "refused", "allowed", null, null)),
                afterARestart("github.com").audit());
    }

    @Test
    void aHostTheModelAsksForWaitsForTheOwner() {
        EgressHosts list = afterARestart("github.com");

        Outcome asked = list.propose("api.example.com", "to read\n\"prices\"\u0007", MODEL, ORIGIN);

        assertEquals(Status.PENDING, asked.status());
        assertEquals("request-1", asked.requestId());
        assertFalse(list.allows("api.example.com", 443));
        assertEquals("Let commands connect to api.example.com. They could then also send data there. "
                + "The agent says: \"to read prices\"", gate.preview);

        assertEquals("Commands can reach api.example.com.", list.applyApproved(gate.approved()));
        assertTrue(list.allows("api.example.com", 443));
        assertEquals(new PermissionAuditEntry(NOW, "model:conversation", "telegram", "host api.example.com", "refused",
                "allowed", "messaging:telegram:42", "request-1"), list.audit().getFirst());

        assertEquals("Commands can already reach api.example.com.", list.applyApproved(gate.approved()));
        assertEquals(1, list.audit().size());
    }

    @Test
    void theCardSaysThatAWildcardIsEveryNameBelow() {
        afterARestart("github.com").propose("*.example.com", " ", MODEL, ORIGIN);

        assertEquals("Let commands connect to every name below example.com. They could then also send data there.",
                gate.preview);
    }

    @Test
    void aFullQueueIsToldToTheModel() {
        gate.full = true;
        assertEquals(new Outcome(Status.REJECTED, "too many requests are already waiting for the owner", null),
                afterARestart("github.com").propose("example.com", "", MODEL, ORIGIN));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "*", "*.com", "https://example.com/", "10.0.0.1" })
    void whatIsNotAHostIsNeitherAddedNorAskedFor(String host) {
        EgressHosts list = afterARestart("github.com");

        assertEquals(Status.REJECTED, list.add(host, OWNER).status());
        assertEquals(Status.REJECTED, list.propose(host, "", MODEL, ORIGIN).status());
        assertEquals("", gate.preview);
        assertEquals(1, list.list().size());
    }

    @Test
    void aHostOnTheListIsNotAskedForAndOneThatIsNotCannotBeRemoved() {
        EgressHosts list = afterARestart("github.com");

        assertEquals(Status.UNCHANGED, list.propose("GitHub.com", "", MODEL, ORIGIN).status());
        assertEquals("", gate.preview);
        assertEquals(Status.REJECTED, list.remove("example.com", OWNER).status());
    }

    @Test
    void theOpenModeHasNoListToChange() {
        EgressHosts hosts = beforeTheStart("github.com");

        assertEquals(List.of(), hosts.list());
        assertEquals(Status.REJECTED, hosts.add("example.com", OWNER).status());
        assertEquals(Status.REJECTED, hosts.remove("github.com", OWNER).status());
        assertEquals(Status.REJECTED, hosts.propose("example.com", "", MODEL, ORIGIN).status());
        assertFalse(hosts.allows("github.com", 443));
    }

    @ParameterizedTest
    @ValueSource(strings = { "{", "{\"added\":[\"*\"]}" })
    void anUnreadableListStopsTheStart(String content) throws IOException {
        Files.writeString(directory.resolve("hosts.json"), content);

        assertThrows(IllegalStateException.class, () -> afterARestart("github.com"));
    }

    /** Records what the owner is asked. */
    private static final class Gate implements ApprovalGate {

        private boolean full;
        private String arguments = "";
        private String preview = "";

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<String> requestOwnerAction(String action, String asked, String shown,
                AgentDeliveryContext.Snapshot origin) {
            assertEquals(EgressHostAction.ACTION_NAME, action);
            assertEquals(ORIGIN, origin);
            if (full) {
                return Optional.empty();
            }
            arguments = asked;
            preview = shown;
            return Optional.of("request-1");
        }

        @Override
        public int pendingCount() {
            return 0;
        }

        private ApprovalRequest approved() {
            return new ApprovalRequest("request-1", EgressHostAction.ACTION_NAME, arguments, "", preview, null, "telegram",
                    "42", null, ApprovalStatus.APPROVED, NOW, NOW, NOW, "messaging:telegram:42", null);
        }
    }
}
