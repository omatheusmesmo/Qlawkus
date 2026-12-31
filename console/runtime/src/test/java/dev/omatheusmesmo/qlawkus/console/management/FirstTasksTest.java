package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FirstTasksTest {

    private static final List<FirstTaskCatalog.Entry> CATALOG = List.of(
            new FirstTaskCatalog.Entry("remember", "Remember", "Remember this.", List.of("rememberFact", "updateUserProfile")),
            new FirstTaskCatalog.Entry("web", "Search", "Search the web.", List.of("searchWeb")),
            new FirstTaskCatalog.Entry("mail", "Mail", "Read my mail.", List.of("listEmails")));

    @TempDir
    Path temp;

    private Path file;
    private Set<String> tools = Set.of("rememberFact", "searchWeb");

    @BeforeEach
    void locate() {
        file = temp.resolve("console/first-tasks.json");
    }

    @Test
    void onlyTheTasksSomeToolCanCarryOutAreShown() {
        FirstTasks tasks = started(() -> false);
        assertEquals(List.of("remember", "web"), open(tasks));

        tools = Set.of("listEmails", "updateUserProfile");
        assertEquals(List.of("remember", "mail"), open(tasks));
    }

    @Test
    void aSuccessfulCallTicksItsTaskAndTheTickOutlivesARestart() {
        started(() -> false).succeeded("updateUserProfile");

        FirstTasks restarted = started(() -> true);
        assertEquals(List.of(new FirstTaskView("remember", "Remember", "Remember this.", true),
                new FirstTaskView("web", "Search", "Search the web.", false)), restarted.open());
    }

    @Test
    void theListGoesAwayForGoodOnceEverythingShownIsDone() {
        FirstTasks tasks = started(() -> false);
        tasks.succeeded("rememberFact");
        tasks.succeeded("searchWeb");
        assertEquals(List.of(), open(tasks));

        tools = Set.of("rememberFact", "searchWeb", "listEmails");
        assertEquals(List.of(), open(tasks));
        assertEquals(List.of(), open(started(() -> false)));
    }

    /** A guest or a worker of a crew is offered fewer tools, so what their turn sees must not close the list. */
    @Test
    void aTurnWithFewerToolsDoesNotCloseTheList() {
        FirstTasks tasks = started(() -> false);
        tools = Set.of("searchWeb");
        tasks.succeeded("searchWeb");

        tools = Set.of("rememberFact", "searchWeb");
        assertEquals(List.of("remember", "web"), open(tasks));
    }

    @Test
    void aDismissedListStaysAwayAndIsNotWrittenAgain() throws IOException {
        FirstTasks tasks = started(() -> false);
        tasks.dismiss();
        String kept = Files.readString(file);
        tasks.succeeded("rememberFact");

        assertEquals(List.of(), open(tasks));
        assertEquals(kept, Files.readString(file));
        assertEquals(List.of(), open(started(() -> false)));
    }

    @Test
    void anAgentAlreadyInUseNeverShowsTheList() {
        assertEquals(List.of(), open(started(() -> true)));
        assertEquals(List.of(), open(started(() -> false)));
    }

    /** Only the first start asks: by the next one, an agent that was new has a conversation. */
    @Test
    void aNewAgentKeepsTheListAfterItsFirstConversation() {
        started(() -> false);
        assertEquals(List.of("remember", "web"), open(started(() -> {
            throw new AssertionError("the first start had decided");
        })));
    }

    @Test
    void anAgentThatCannotBeReadShowsNothingAndDecidesOnTheNextStart() {
        assertEquals(List.of(), open(started(() -> {
            throw new IllegalStateException("no database yet");
        })));
        assertFalse(Files.exists(file));
        assertEquals(List.of("remember", "web"), open(started(() -> false)));
    }

    @Test
    void aFileThatCannotBeReadShowsNothing() throws IOException {
        Files.createDirectories(file.getParent());
        for (String content : List.of("{", "{\"done\":[],\"closed\":\"LATER\"}", "[]")) {
            Files.writeString(file, content);
            assertEquals(List.of(), open(started(() -> false)), content);
        }
    }

    @Test
    void aDiskThatRefusesTheFileCostsOnlyTheMemoryOfIt() throws IOException {
        Files.writeString(temp.resolve("console"), "a file where the folder goes");
        FirstTasks tasks = started(() -> false);
        tasks.succeeded("searchWeb");

        assertTrue(tasks.open().stream().filter(task -> task.id().equals("web")).allMatch(FirstTaskView::done));
    }

    @Test
    void thePromptOfATaskIsGivenOnlyWhileItIsShown() {
        FirstTasks tasks = started(() -> false);
        assertEquals(Optional.of("Search the web."), tasks.promptOf("web"));
        assertEquals(Optional.empty(), tasks.promptOf("mail"));
        assertEquals(Optional.empty(), tasks.promptOf(null));

        tasks.dismiss();
        assertEquals(Optional.empty(), tasks.promptOf("web"));
    }

    @Test
    void anEmptyCatalogWritesNothing() {
        FirstTasks tasks = new FirstTasks(List.of(), file, () -> tools, () -> false);
        tasks.begin();
        tasks.succeeded("rememberFact");
        tasks.dismiss();

        assertEquals(List.of(), tasks.open());
        assertFalse(Files.exists(file));
    }

    private FirstTasks started(BooleanSupplier used) {
        FirstTasks tasks = new FirstTasks(CATALOG, file, () -> tools, used);
        tasks.begin();
        return tasks;
    }

    private static List<String> open(FirstTasks tasks) {
        return tasks.open().stream().map(FirstTaskView::id).toList();
    }
}
