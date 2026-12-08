package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class UnattendedFloorTest {

    private final UnattendedFloor rule = new UnattendedFloor(new ToolAccessRegistry(List.of(
            entry("deleteFile", AccessClass.DELETE),
            entry("applyPatch", AccessClass.DELETE),
            entry("sendEmail", AccessClass.SEND),
            entry("listEvents", AccessClass.READ),
            entry("runCommand", AccessClass.EXECUTE))));

    @Test
    void aDeleteAndASendAlwaysWaitForTheOwner() {
        assertTrue(rule.mustWait("deleteFile"));
        assertTrue(rule.mustWait("applyPatch"));
        assertTrue(rule.mustWait("sendEmail"));
    }

    @Test
    void everythingElseIsLeftToTheMatrixAndTheRemainingRequirements() {
        assertFalse(rule.mustWait("listEvents"));
        assertFalse(rule.mustWait("runCommand"));
        assertFalse(rule.mustWait("aToolTheBuildNeverSaw"));
    }

    @Test
    void aRemoteToolTheMatrixClassifiesAsADeleteOrASendAlsoWaits() {
        UnattendedFloor withRemote = new UnattendedFloor(new ToolAccessRegistry(List.of()), List.of(
                tool -> Optional.of(new DynamicToolAccess(switch (tool) {
                    case "remote_drop" -> AccessClass.DELETE;
                    case "remote_post" -> AccessClass.SEND;
                    default -> AccessClass.READ;
                }, "hint"))));

        assertTrue(withRemote.mustWait("remote_drop"));
        assertTrue(withRemote.mustWait("remote_post"));
        assertFalse(withRemote.mustWait("remote_look"));
    }

    private static ToolAccessEntry entry(String name, AccessClass access) {
        return new ToolAccessEntry(name, access, AccessSource.DECLARED, "Bean#" + name);
    }
}
