package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ShellApprovalSummaryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void runningACommandQuotesItAndNamesTheWorkspace() throws Exception {
        ApprovalEffect effect = describe("runCommand", "{\"command\":\"rm -rf build\"}");

        assertEquals("Approve running a command?", effect.title());
        assertEquals("Run \"rm -rf build\" in the workspace", effect.summary());
        assertEquals("Run", effect.approveLabel());
        assertEquals("Don't run", effect.denyLabel());
    }

    @Test
    void aWorkingDirectoryIsNamed() throws Exception {
        assertEquals("Run \"ls\" in /srv/app",
                describe("runCommand", "{\"command\":\"ls\",\"workdir\":\"/srv/app\"}").summary());
    }

    @Test
    void aLongCommandIsCutAndNeverSpansLines() throws Exception {
        ApprovalEffect effect = describe("runCommand", "{\"command\":\"echo a\\n" + "b".repeat(1000) + "\"}");

        assertTrue(effect.summary().length() < 140, effect.summary());
        assertFalse(effect.summary().contains("\n"));
    }

    @Test
    void startingAJobQuotesTheCommandAndSaysItRunsInTheBackground() throws Exception {
        ApprovalEffect effect = describe("startJob", "{\"command\":\"mvn verify\",\"workdir\":\"app\",\"label\":\"build\"}");

        assertEquals("Approve starting a background job?", effect.title());
        assertEquals("Run \"mvn verify\" in app in the background", effect.summary());
        assertEquals("Start", effect.approveLabel());
    }

    @Test
    void anInstalledSkillScriptNamesTheSkillAndScriptButNotItsArguments() throws Exception {
        ApprovalEffect effect = describe("runInstalledSkillScript",
                "{\"skill\":\"backup\",\"script\":\"run.sh\",\"args\":[\"--token=SECRET-123\"]}");

        assertEquals("Approve running a skill script?", effect.title());
        assertEquals("Run the script \"run.sh\" of the skill \"backup\"", effect.summary());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void deletingAWorkspaceFileNamesThePath() throws Exception {
        ApprovalEffect effect = describe("deleteFile", "{\"path\":\"notes/todo.md\"}");

        assertEquals("Approve deleting a file?", effect.title());
        assertEquals("Delete the file \"notes/todo.md\" in the workspace", effect.summary());
        assertEquals("Delete", effect.approveLabel());
        assertEquals("Keep", effect.denyLabel());
    }

    @Test
    void applyingAPatchNamesTheWorkspaceAndNeverShowsItsText() throws Exception {
        ApprovalEffect effect = describe("applyPatch",
                "{\"patch\":\"*** Begin Patch\\n*** Add File: notes.md\\n+SECRET-123\\n*** End Patch\"}");

        assertEquals("Approve applying a workspace patch?", effect.title());
        assertEquals("Apply a multi-file patch to the workspace files", effect.summary());
        assertEquals("Apply", effect.approveLabel());
        assertEquals("Don't apply", effect.denyLabel());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void anotherToolIsNotDescribed() throws Exception {
        assertEquals(Optional.empty(), ShellSummaries.TABLE.describe("readFile", JSON.readTree("{}")));
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return ShellSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
