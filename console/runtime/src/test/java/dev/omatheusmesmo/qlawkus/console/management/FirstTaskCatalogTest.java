package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FirstTaskCatalogTest {

    @TempDir
    Path temp;

    @Test
    void theBundledTasksGoFromMemoryToTheTools() {
        assertEquals(List.of("remember", "recall", "reminder", "web", "calendar", "mail", "files"),
                ids(FirstTaskCatalog.load(Optional.empty())));
    }

    @Test
    void aFileReplacesTheBundledTasksAndItsInvalidEntriesAreLeftOut() throws IOException {
        Path file = file("""
                [{"id":"house","title":"Turn on the lights","prompt":"Turn on the lights.","tools":["lights"]},
                 {"id":"No Good","title":"T","prompt":"P","tools":["lights"]},
                 {"id":"no-tools","title":"T","prompt":"P","tools":[]},
                 {"id":"no-prompt","title":"T","tools":["lights"]},
                 {"id":"house","title":"Again","prompt":"Again.","tools":["lights"]}]
                """);

        assertEquals(List.of(new FirstTaskCatalog.Entry("house", "Turn on the lights", "Turn on the lights.",
                List.of("lights"))), FirstTaskCatalog.load(Optional.of(file)));
    }

    @Test
    void anEmptyListTurnsThemOffAndAFileThatCannotBeReadDoesTheSame() throws IOException {
        assertEquals(List.of(), FirstTaskCatalog.load(Optional.of(file("[]"))));
        assertEquals(List.of(), FirstTaskCatalog.load(Optional.of(file("not json"))));
        assertEquals(List.of(), FirstTaskCatalog.load(Optional.of(temp.resolve("missing.json"))));
    }

    private Path file(String content) throws IOException {
        return Files.writeString(temp.resolve("tasks.json"), content);
    }

    private static List<String> ids(List<FirstTaskCatalog.Entry> entries) {
        return entries.stream().map(FirstTaskCatalog.Entry::id).toList();
    }
}
