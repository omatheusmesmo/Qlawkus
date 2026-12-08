package dev.omatheusmesmo.qlawkus.tools.google.drive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class DriveApprovalSummaryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void trashingAFileOffersTrashOrKeepWithoutTheOpaqueId() throws Exception {
        ApprovalEffect effect = describe("trashFile", "{\"fileId\":\"1AbCdEf\"}");

        assertEquals("Approve trashing a Drive file?", effect.title());
        assertEquals("Move a Drive file to the trash", effect.summary());
        assertEquals("Trash", effect.approveLabel());
        assertEquals("Keep", effect.denyLabel());
        assertFalse(effect.summary().contains("1AbCdEf"));
    }

    @Test
    void sharingNamesWhoGetsAccessAndAsWhat() throws Exception {
        ApprovalEffect effect = describe("shareFile", "{\"fileId\":\"f\",\"email\":\"ana@example.com\",\"role\":\"writer\"}");

        assertEquals("Approve sharing a Drive file?", effect.title());
        assertEquals("Share a Drive file with ana@example.com as writer", effect.summary());
        assertEquals("Share", effect.approveLabel());
        assertEquals("Don't share", effect.denyLabel());
    }

    @Test
    void sharingWithNoRoleSaysReader() throws Exception {
        assertEquals("Share a Drive file with ana@example.com as reader",
                describe("shareFile", "{\"fileId\":\"f\",\"email\":\"ana@example.com\"}").summary());
    }

    @Test
    void anotherToolIsNotDescribed() throws Exception {
        assertEquals(Optional.empty(), DriveSummaries.TABLE.describe("listDriveFiles", JSON.readTree("{}")));
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return DriveSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
