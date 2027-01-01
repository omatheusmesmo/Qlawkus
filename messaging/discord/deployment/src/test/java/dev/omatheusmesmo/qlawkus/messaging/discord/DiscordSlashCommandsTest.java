package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import discord4j.discordjson.json.ApplicationCommandOptionChoiceData;

class DiscordSlashCommandsTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final String OTHER_ID = "fedcba9876543210fedcba9876543210";

    private MessagingAuthService auth;
    private ApprovalService approvals;
    private DiscordSlashCommands commands;

    @BeforeEach
    void setUp() {
        auth = mock(MessagingAuthService.class);
        approvals = mock(ApprovalService.class);
        commands = new DiscordSlashCommands(approvals, auth);
    }

    @Test
    void anAllowlistedUsersSlashApproveIsThePlainApproveCommandFromThatUser() {
        when(auth.mayCommand(any())).thenReturn(true);

        DiscordApprovalButtons.Press press = commands.decision("approve", ID, "9", "7");

        assertEquals(DiscordApprovalButtons.Outcome.DECIDE, press.outcome());
        MessagingMessage command = press.command();
        assertEquals("/approve " + ID, command.text());
        assertEquals("discord", command.providerId());
        assertEquals("9", command.chatId());
        assertEquals("7", command.userId());
    }

    @Test
    void aSlashDenyIsThePlainDenyCommand() {
        when(auth.mayCommand(any())).thenReturn(true);

        assertEquals("/deny " + ID, commands.decision("deny", ID, "9", "7").command().text());
    }

    @Test
    void aSlashCommandFromAUserOutsideTheAllowlistDecidesNothing() {
        when(auth.mayCommand(any())).thenReturn(false);

        DiscordApprovalButtons.Press press = commands.decision("approve", ID, "9", "666");

        assertEquals(DiscordApprovalButtons.Outcome.REJECT, press.outcome());
        assertNull(press.command());
    }

    @Test
    void theAllowlistIsAskedAboutTheUserWhoTypedTheCommand() {
        when(auth.mayCommand(any())).thenReturn(true);

        commands.decision("approve", ID, "9", "7");

        ArgumentCaptor<MessagingMessage> asked = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(auth).mayCommand(asked.capture());
        assertEquals("7", asked.getValue().userId());
        assertEquals("discord", asked.getValue().providerId());
    }

    @Test
    void aMalformedIdIsIgnoredWithoutAskingTheAllowlist() {
        when(auth.mayCommand(any())).thenReturn(true);

        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.decision("approve", "nope", "9", "7").outcome());
        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.decision("approve", ID + " extra", "9", "7").outcome());
        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.decision("approve", "", "9", "7").outcome());
        verify(auth, never()).mayCommand(any());
    }

    @Test
    void aVerbOtherThanApproveOrDenyIsIgnored() {
        when(auth.mayCommand(any())).thenReturn(true);

        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.decision("forget", ID, "9", "7").outcome());
    }

    @Test
    void crewStatusIsAnOrdinaryTurnFromTheUserWhoAskedAndNamesTheCrewStatusTool() {
        when(auth.mayCommand(any())).thenReturn(true);

        DiscordApprovalButtons.Press press = commands.crewStatus("9", "7");

        assertEquals(DiscordApprovalButtons.Outcome.DECIDE, press.outcome());
        assertTrue(press.command().text().contains("crewStatus"));
        assertEquals("7", press.command().userId());
        assertEquals("9", press.command().chatId());
    }

    @Test
    void crewStatusFromAUserOutsideTheAllowlistIsRejected() {
        when(auth.mayCommand(any())).thenReturn(false);

        assertEquals(DiscordApprovalButtons.Outcome.REJECT, commands.crewStatus("9", "666").outcome());
    }

    @Test
    void resetIsThePlainResetCommandFromTheUserWhoTypedIt() {
        when(auth.mayCommand(any())).thenReturn(true);

        DiscordApprovalButtons.Press press = commands.reset("9", "7");

        assertEquals(DiscordApprovalButtons.Outcome.DECIDE, press.outcome());
        assertEquals("/reset", press.command().text());
        assertEquals("9", press.command().chatId());
        assertEquals("7", press.command().userId());
    }

    @Test
    void pauseIsThePlainMessageWithTheActionWhenThereIsOne() {
        when(auth.mayCommand(any())).thenReturn(true);

        assertEquals("/pause", commands.pause("", "9", "7").command().text());
        assertEquals("/pause off", commands.pause("off", "9", "7").command().text());
    }

    @Test
    void pauseFromAUserOutsideTheAllowlistIsRejected() {
        when(auth.mayCommand(any())).thenReturn(false);

        assertEquals(DiscordApprovalButtons.Outcome.REJECT, commands.pause("off", "9", "666").outcome());
    }

    @Test
    void resetFromAUserOutsideTheAllowlistIsRejected() {
        when(auth.mayCommand(any())).thenReturn(false);

        assertEquals(DiscordApprovalButtons.Outcome.REJECT, commands.reset("9", "666").outcome());
    }

    @Test
    void noteBecomesAPlainNoteCommandWithOrWithoutAWorker() {
        when(auth.mayCommand(any())).thenReturn(true);

        DiscordApprovalButtons.Press wholeCrew = commands.note("7f3a", "", "skip archived repos", "9", "7");
        assertEquals(DiscordApprovalButtons.Outcome.DECIDE, wholeCrew.outcome());
        assertEquals("/note 7f3a skip archived repos", wholeCrew.command().text());

        DiscordApprovalButtons.Press oneWorker = commands.note("7f3a", "scan", "focus on pricing", "9", "7");
        assertEquals("/note 7f3a scan focus on pricing", oneWorker.command().text());
    }

    @Test
    void noteWithNoCrewOrTextIsIgnored() {
        when(auth.mayCommand(any())).thenReturn(true);

        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.note("", "", "x", "9", "7").outcome());
        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.note("7f3a", "", "", "9", "7").outcome());
        verify(auth, never()).mayCommand(any());
    }

    @Test
    void retryBecomesAPlainRetryCommandAloneOrForOneWorker() {
        when(auth.mayCommand(any())).thenReturn(true);

        assertEquals("/retry", commands.retry("", "", "", "9", "7").command().text());
        assertEquals("/retry 7f3a scan", commands.retry("7f3a", "scan", "", "9", "7").command().text());
        assertEquals("/retry 7f3a scan skip page 2",
                commands.retry("7f3a", "scan", "skip page 2", "9", "7").command().text());
    }

    @Test
    void retryThatNamesOnlyPartOfTheWorkerIsIgnored() {
        when(auth.mayCommand(any())).thenReturn(true);

        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.retry("7f3a", "", "", "9", "7").outcome());
        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.retry("", "scan", "", "9", "7").outcome());
        assertEquals(DiscordApprovalButtons.Outcome.IGNORE, commands.retry("", "", "hurry", "9", "7").outcome());
        verify(auth, never()).mayCommand(any());
    }

    @Test
    void autocompleteForAUserOutsideTheAllowlistIsEmptyAndNeverReadsTheQueue() {
        when(auth.mayCommand(any())).thenReturn(false);
        when(approvals.list()).thenReturn(List.of(pending(ID, "shell", "rm -rf", "discord", "9")));

        assertTrue(commands.suggestions("", "9", "666").isEmpty());
        verify(approvals, never()).list();
    }

    @Test
    void autocompleteListsOnlyPendingRequestsOfThisDiscordConversation() {
        when(auth.mayCommand(any())).thenReturn(true);
        when(approvals.list()).thenReturn(List.of(
                pending(ID, "shell", "ls", "discord", "9"),
                pending(OTHER_ID, "shell", "ls", "discord", "10"),
                pending("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "shell", "ls", "telegram", "9"),
                request("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "shell", "ls", "discord", "9", ApprovalStatus.EXECUTED,
                        Instant.now().plusSeconds(60)),
                request("cccccccccccccccccccccccccccccccc", "shell", "ls", "discord", "9", ApprovalStatus.PENDING,
                        Instant.now().minusSeconds(60))));

        List<ApplicationCommandOptionChoiceData> choices = commands.suggestions("", "9", "7");

        assertEquals(1, choices.size());
        assertEquals(ID, choices.get(0).value());
    }

    @Test
    void autocompleteLabelsNameTheToolAndThePreviewAndStayWithinDiscordsLimit() {
        when(auth.mayCommand(any())).thenReturn(true);
        when(approvals.list()).thenReturn(List.of(
                pending(ID, "runShell", "ls -la", "discord", "9"),
                pending(OTHER_ID, "writeFile", "x".repeat(500), "discord", "9")));

        List<ApplicationCommandOptionChoiceData> choices = commands.suggestions("", "9", "7");

        assertEquals(2, choices.size());
        assertTrue(choices.get(0).name().contains("runShell"));
        assertTrue(choices.get(0).name().contains("ls -la"));
        for (ApplicationCommandOptionChoiceData choice : choices) {
            assertTrue(choice.name().length() <= 100, choice.name());
        }
    }

    @Test
    void aBlankPreviewFallsBackToRunAndTheToolName() {
        when(auth.mayCommand(any())).thenReturn(true);
        when(approvals.list()).thenReturn(List.of(pending(ID, "runShell", "  ", "discord", "9")));

        assertTrue(commands.suggestions("", "9", "7").get(0).name().contains("Run runShell"));
    }

    @Test
    void labelsArePlainSingleLineText() {
        when(auth.mayCommand(any())).thenReturn(true);
        when(approvals.list()).thenReturn(List.of(
                pending(ID, "runShell", "line one\n\n   line\ttwo\u0007\u202E <@everyone> **bold**", "discord", "9")));

        String name = commands.suggestions("", "9", "7").get(0).name();

        assertTrue(name.chars().noneMatch(c -> Character.isISOControl(c) || c == '\u202E'), name);
        assertTrue(name.contains("line one line two"), name);
    }

    @Test
    void autocompleteAtMostTwentyFiveChoicesAndFiltersByWhatWasTyped() {
        when(auth.mayCommand(any())).thenReturn(true);
        List<ApprovalRequest> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(pending(String.format("%032x", i), "shell", "cmd " + i, "discord", "9"));
        }
        when(approvals.list()).thenReturn(many);

        assertEquals(25, commands.suggestions("", "9", "7").size());
        List<ApplicationCommandOptionChoiceData> typed = commands.suggestions("cmd 39", "9", "7");
        assertEquals(1, typed.size());
        assertEquals(String.format("%032x", 39), typed.get(0).value());
    }

    private static ApprovalRequest pending(String id, String tool, String preview, String providerId, String chatId) {
        return request(id, tool, preview, providerId, chatId, ApprovalStatus.PENDING, Instant.now().plusSeconds(600));
    }

    private static ApprovalRequest request(String id, String tool, String preview, String providerId, String chatId,
            ApprovalStatus status, Instant expiresAt) {
        return new ApprovalRequest(id, tool, "{}", "hash", preview, "memory", providerId, chatId, status,
                Instant.now(), expiresAt, null, null, null);
    }
}
