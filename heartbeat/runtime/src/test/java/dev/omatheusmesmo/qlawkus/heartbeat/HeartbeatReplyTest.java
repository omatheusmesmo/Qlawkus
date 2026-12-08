package dev.omatheusmesmo.qlawkus.heartbeat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HeartbeatReplyTest {

    @Test
    void aShortReplyCarryingTheTokenAtEitherEndIsAcknowledgedAndDropped() {
        assertTrue(HeartbeatReply.parse("HEARTBEAT_OK", 300).acknowledged());
        assertTrue(HeartbeatReply.parse("  HEARTBEAT_OK all quiet\n", 300).acknowledged());
        assertTrue(HeartbeatReply.parse("Nothing to report. HEARTBEAT_OK", 300).acknowledged());
    }

    @Test
    void nothingToSayIsAnAcknowledgement() {
        assertTrue(HeartbeatReply.parse(null, 300).acknowledged());
        assertTrue(HeartbeatReply.parse("  \n", 300).acknowledged());
    }

    @Test
    void aReplyWithoutTheTokenIsAnAlertKeptVerbatim() {
        var reply = HeartbeatReply.parse("Loki shows 12 errors in the last hour.", 300);
        assertFalse(reply.acknowledged());
        assertEquals("Loki shows 12 errors in the last hour.", reply.alert());
    }

    @Test
    void aTokenInTheMiddleDoesNotAcknowledge() {
        var reply = HeartbeatReply.parse("Disk is full. HEARTBEAT_OK is what I would say if it were not.", 300);
        assertFalse(reply.acknowledged());
        assertEquals("Disk is full. HEARTBEAT_OK is what I would say if it were not.", reply.alert());
    }

    @Test
    void aLongReplyWithTheTokenIsStillAnAlertWithTheTokenRemoved() {
        String body = "Error spike on the scheduler. ".repeat(20).strip();
        var reply = HeartbeatReply.parse(body + " HEARTBEAT_OK", 100);
        assertFalse(reply.acknowledged());
        assertEquals(body, reply.alert());
    }
}
