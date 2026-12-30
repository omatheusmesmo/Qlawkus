package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

class ImportServiceTest {

    @TempDir
    Path directory;

    private final List<String> saved = new ArrayList<>();

    /** One item for each entry, named after it. */
    private class Lines implements ImportPart {

        private final String name;

        private Lines(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public List<ImportItem> plan(ImportEntries entries) throws IOException {
            List<ImportItem> items = new ArrayList<>();
            for (String entry : entries.names()) {
                items.add(switch (entry) {
                    case "known" -> ImportItem.unchanged(entry);
                    case "old" -> ImportItem.skip(entry, "too old");
                    case "broken" -> throw new ImportRefusedException("broken");
                    case "failing" -> ImportItem.add(entry, () -> {
                        throw new IllegalArgumentException("disk is full");
                    });
                    default -> ImportItem.add(entry, () -> saved.add(name + "/" + entry));
                });
            }
            return items;
        }

        @Override
        public List<String> finish() {
            saved.add(name + " finished");
            return List.of("note");
        }
    }

    @Test
    void aFailureIsReportedAndTheRestIsStillImported() throws IOException {
        ImportReport report = run(false, "a/failing", "a/new", "a/known", "a/old", "b/new", "c/entry");

        assertEquals(List.of("a/new", "a finished", "b/new", "b finished"), saved);
        ImportReport.Part first = report.parts().getFirst();
        assertEquals(1, first.imported());
        assertEquals(1, first.unchanged());
        assertEquals(List.of(new ImportReport.Note("old", "too old")), first.skipped());
        assertEquals(List.of(new ImportReport.Note("failing", "IllegalArgumentException: disk is full")), first.failed());
        assertEquals(List.of("note"), first.notes());
        assertEquals(List.of("c/entry"), report.ignored());
        assertFalse(report.isComplete());

        saved.clear();
        assertTrue(run(false, "a/known", "b/new").isComplete());
        assertEquals(List.of("b/new", "b finished"), saved, "a part that wrote nothing has nothing to finish");
    }

    @Test
    void aTrialSaysTheSameAndWritesNothing() throws IOException {
        ImportReport trial = run(true, "a/new", "a/known", "b/new");

        assertEquals(List.of(), saved);
        ImportReport real = run(false, "a/new", "a/known", "b/new");
        assertEquals(real.parts().stream().map(ImportReport.Part::imported).toList(),
                trial.parts().stream().map(ImportReport.Part::imported).toList());
    }

    @Test
    void anEntryThatCannotBeReadStopsEverythingBeforeTheFirstWrite() {
        assertThrows(ImportRefusedException.class, () -> run(false, "a/new", "b/broken"));

        assertEquals(List.of(), saved);
    }

    @Test
    void aRefusedImportDoesNotBlockTheNextOneAndTwoNeverRunTogether() throws IOException {
        ImportService[] service = new ImportService[1];
        List<Throwable> second = new ArrayList<>();
        ImportPart nested = new Lines("a") {
            @Override
            public List<String> finish() {
                second.add(assertThrows(ImportBusyException.class,
                        () -> service[0].run(Archives.of(directory, "a/new", ""), false)));
                return List.of();
            }
        };
        service[0] = service(nested);
        assertThrows(ImportRefusedException.class,
                () -> service[0].run(Archives.of(directory, "a/broken", ""), false));

        service[0].run(Archives.of(directory, "a/new", ""), false);

        assertEquals(1, second.size());
    }

    private ImportReport run(boolean dryRun, String... names) throws IOException {
        String[] entries = new String[names.length * 2];
        for (int i = 0; i < names.length; i++) {
            entries[2 * i] = names[i];
            entries[2 * i + 1] = "";
        }
        return service(new Lines("b"), new Lines("a")).run(Archives.of(directory, entries), dryRun);
    }

    private static ImportService service(ImportPart... parts) {
        return new ImportService(List.of(parts), new SecretRedactor(mock(ChildEnvironment.class)),
                ImportSource.Limits.DEFAULT);
    }
}
