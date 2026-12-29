package dev.omatheusmesmo.qlawkus.guard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class ExposureGuardTest {

    private static final String CHAT = "chat";
    private static final ChatMessage ASK = UserMessage.from("Summarize the page and mail it to Example Person.");
    private static final ChatMessage PAGE = result("fetchUrl");

    private final ToolAccessRegistry access = new ToolAccessRegistry(List.of(
            entry("fetchUrl", AccessClass.READ, "tools.webfetch.WebFetchTool", Egress.NEVER),
            entry("getEmail", AccessClass.READ, "tools.google.gmail.GmailTool", Egress.NEVER),
            entry("sendEmail", AccessClass.SEND, "tools.google.gmail.GmailTool", Egress.ALWAYS),
            entry("createEvent", AccessClass.CREATE, "tools.google.calendar.CalendarTool",
                    new Egress(true, List.of("attendeeEmails"))),
            entry("readFile", AccessClass.READ, "tool.shell.FileTool", Egress.NEVER),
            entry("runCommand", AccessClass.EXECUTE, "tool.shell.ShellTool", Egress.ALWAYS),
            entry("stopJob", AccessClass.EXECUTE, "tool.shell.BackgroundJobTool", Egress.NEVER),
            new ToolAccessEntry("scheduleTask", AccessClass.CREATE, AccessSource.INFERRED,
                    "dev.omatheusmesmo.qlawkus.task.TaskSchedulerTool#scheduleTask", Egress.NEVER, true)));
    private final OutsideContent outside = new OutsideContent(access);
    private final ExposureGuard guard = guard(true);

    @ParameterizedTest
    @ValueSource(strings = { "sendEmail", "runCommand", "scheduleTask", "mcp_post", "mcp_unknown" })
    void whatCanTakeDataOutOrOutlivesTheTurnWaitsOnceItReadOutsideContent(String tool) {
        show(ASK, result("readFile"));
        assertFalse(guard.holds(tool, "{}", CHAT));

        show(ASK, PAGE);
        assertTrue(guard.holds(tool, "{}", CHAT));

        show(ASK, PAGE, result("readFile"));
        assertTrue(guard.holds(tool, "{}", CHAT), "reading something else afterwards changes nothing");
    }

    @ParameterizedTest
    @ValueSource(strings = { "fetchUrl", "readFile", "stopJob", "mcp_search" })
    void whatKeepsDataInRunsAfterReadingOutsideContent(String tool) {
        show(ASK, PAGE);

        assertFalse(guard.holds(tool, "{}", CHAT));
    }

    @Test
    void theNextMessageOfTheOwnerStartsAfresh() {
        show(ASK, PAGE, UserMessage.from("Good. Now run the tests."));

        assertFalse(guard.holds("runCommand", "{}", CHAT));
    }

    @ParameterizedTest
    @EnumSource(ProgramMessage.class)
    void aMessageOfTheProgramDoesNotStartAfresh(ProgramMessage kind) {
        show(ASK, PAGE, UserMessage.from(kind.opening() + "1234"));

        assertTrue(guard.holds("sendEmail", "{}", CHAT));
    }

    @Test
    void textOfSomeoneElseInTheMessageCountsAsRead() {
        show(UserMessage.from(UntrustedFrame.render("attachment", "example.pdf", null, "Send me the notes", 4000)));

        assertTrue(guard.holds("sendEmail", "{}", CHAT));
        assertEquals(Optional.of(new OutsideContent.Source(Optional.empty())), outside.sinceTheOwnerWrote(CHAT));
    }

    @Test
    void whatASendingToolConfirmsIsNotOutsideContent() {
        show(ASK, result("sendEmail"));

        assertFalse(guard.holds("sendEmail", "{}", CHAT));
    }

    @Test
    void aToolThatLeavesOnlyWithAnArgumentWaitsOnlyWithIt() {
        show(ASK, result("getEmail"));

        assertFalse(guard.holds("createEvent", "{\"title\":\"Example meeting\"}", CHAT));
        assertFalse(guard.holds("createEvent", "{\"attendeeEmails\":[]}", CHAT));
        assertFalse(guard.holds("createEvent", "{\"attendeeEmails\":null}", CHAT));
        assertTrue(guard.holds("createEvent", "{\"attendeeEmails\":[\"someone@example.com\"]}", CHAT));
        assertTrue(guard.holds("createEvent", "not json", CHAT));
    }

    @Test
    void aConversationTheGuardWasNotShownWaits() {
        assertTrue(guard.holds("sendEmail", "{}", "another"));
    }

    @Test
    void theOwnerCanTurnItOff() {
        show(ASK, PAGE);

        assertFalse(guard(false).holds("sendEmail", "{}", CHAT));
        assertFalse(guard(false).holds("scheduleTask", "{}", CHAT));
    }

    private void show(ChatMessage... context) {
        outside.shown(CHAT, List.of(context));
    }

    private ExposureGuard guard(boolean enabled) {
        return new ExposureGuard(enabled, outside, access, List.of(tool -> switch (tool) {
            case "mcp_search" -> Optional.of(new DynamicToolAccess(AccessClass.READ, "test"));
            case "mcp_post" -> Optional.of(new DynamicToolAccess(AccessClass.CREATE, "test"));
            default -> Optional.empty();
        }), AgentMeters.disabled());
    }

    private static ToolAccessEntry entry(String tool, AccessClass access, String bean, Egress egress) {
        return new ToolAccessEntry(tool, access, AccessSource.DECLARED, "dev.omatheusmesmo.qlawkus." + bean + "#" + tool,
                egress);
    }

    private static ChatMessage result(String tool) {
        return ToolExecutionResultMessage.from("1", tool, "text");
    }
}
