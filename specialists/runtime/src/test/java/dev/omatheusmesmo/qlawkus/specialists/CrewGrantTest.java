package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

class CrewGrantTest {

    @Test
    void readOffersOnlyReads() {
        CrewGrant grant = new CrewGrant(CrewAccess.READ, List.of());

        assertTrue(grant.allows(AccessClass.READ, "listEvents"));
        for (AccessClass other : List.of(AccessClass.CREATE, AccessClass.UPDATE, AccessClass.EXECUTE,
                AccessClass.SEND, AccessClass.DELETE)) {
            assertFalse(grant.allows(other, "tool"), other.name());
        }
    }

    @Test
    void writeAddsCreateAndUpdateButNeverExecuteSendOrDelete() {
        CrewGrant grant = new CrewGrant(CrewAccess.WRITE, List.of());

        assertTrue(grant.allows(AccessClass.READ, "t"));
        assertTrue(grant.allows(AccessClass.CREATE, "t"));
        assertTrue(grant.allows(AccessClass.UPDATE, "t"));
        assertFalse(grant.allows(AccessClass.EXECUTE, "t"));
        assertFalse(grant.allows(AccessClass.SEND, "t"));
        assertFalse(grant.allows(AccessClass.DELETE, "t"));
    }

    @Test
    void executeAddsExecuteButNeverSendOrDelete() {
        CrewGrant grant = new CrewGrant(CrewAccess.EXECUTE, List.of());

        assertTrue(grant.allows(AccessClass.EXECUTE, "t"));
        assertTrue(grant.allows(AccessClass.UPDATE, "t"));
        assertFalse(grant.allows(AccessClass.SEND, "t"));
        assertFalse(grant.allows(AccessClass.DELETE, "t"));
    }

    @Test
    void aToolListNarrowsTheCeilingFurtherAndNeverWidensIt() {
        CrewGrant grant = new CrewGrant(CrewAccess.READ, List.of("listEvents", "runCommand"));

        assertTrue(grant.allows(AccessClass.READ, "listEvents"));
        assertFalse(grant.allows(AccessClass.READ, "readFile"), "not on the list");
        assertFalse(grant.allows(AccessClass.EXECUTE, "runCommand"), "on the list but above the ceiling");
    }

    @Test
    void theAccessWordIsReadCaseInsensitivelyAndOmittedMeansRead() {
        assertEquals(CrewAccess.READ, CrewAccess.parse(null));
        assertEquals(CrewAccess.READ, CrewAccess.parse(" "));
        assertEquals(CrewAccess.EXECUTE, CrewAccess.parse("Execute"));
    }
}
