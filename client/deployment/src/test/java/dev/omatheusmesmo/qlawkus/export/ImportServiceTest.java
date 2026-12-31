package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

class ImportServiceTest {

    @TempDir
    Path directory;

    private static final ImportRequest ADD = new ImportRequest(false, false, null, Set.of());
    private static final String LISTS_A = "{\"formatVersion\":1,\"parts\":[{\"name\":\"a\"}]}";

    private final List<String> saved = new ArrayList<>();
    private final ConversationTurnGate turns = new ConversationTurnGate();
    private final AtomicInteger indexed = new AtomicInteger();
    private boolean diskFull;

    /** One item for each entry, named after it. */
    private class Lines implements ImportPart {

        private final String name;
        private final boolean asked;

        private Lines(String name) {
            this(name, false);
        }

        private Lines(String name, boolean asked) {
            this.name = name;
            this.asked = asked;
        }

        @Override
        public boolean onlyWhenAsked() {
            return asked;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public List<ImportItem> plan(ImportEntries entries, ImportMode mode) throws IOException {
            List<ImportItem> items = new ArrayList<>();
            for (String entry : entries.names()) {
                items.add(switch (entry) {
                    case "known" -> ImportItem.unchanged(entry);
                    case "looser" -> ImportItem.ask(entry, "you decide", () -> saved.add("asked"));
                    case "old" -> ImportItem.skip(entry, "too old");
                    case "broken" -> throw new ImportRefusedException("broken");
                    case "failing" -> ImportItem.add(entry, () -> {
                        throw new IllegalArgumentException("disk is full");
                    });
                    default -> ImportItem.add(entry, () -> saved.add(name + "/" + entry));
                });
            }
            if (mode == ImportMode.REPLACE) {
                items.add(ImportItem.remove("extra", () -> saved.add(name + " without extra")));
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
    void theFactsAreIndexedAfterTheImportAlsoWhenItStopsHalfway() throws IOException {
        List<Integer> before = new ArrayList<>();
        ImportService service = service(new Lines("a") {
            @Override
            public List<String> finish() {
                before.add(indexed.get());
                return List.of();
            }
        });

        service.run(Archives.of(directory, "a/new", ""), ADD);
        assertEquals(List.of(0), before);
        assertEquals(1, indexed.get());

        assertThrows(IllegalStateException.class, () -> service.alone(() -> {
            throw new IllegalStateException("disk is full");
        }));
        assertEquals(2, indexed.get());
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
                        () -> service[0].run(Archives.of(directory, "a/new", ""), ADD)));
                return List.of();
            }
        };
        service[0] = service(nested);
        assertThrows(ImportRefusedException.class,
                () -> service[0].run(Archives.of(directory, "a/broken", ""), ADD));

        service[0].run(Archives.of(directory, "a/new", ""), ADD);

        assertEquals(1, second.size());
    }

    private ImportReport run(boolean dryRun, String... names) throws IOException {
        String[] entries = new String[names.length * 2];
        for (int i = 0; i < names.length; i++) {
            entries[2 * i] = names[i];
            entries[2 * i + 1] = "";
        }
        return service(new Lines("b"), new Lines("a")).run(Archives.of(directory, entries),
                new ImportRequest(dryRun, false, null, Set.of()));
    }

    private ImportService service(ImportPart... parts) {
        return new ImportService(List.of(parts), new SecretRedactor(mock(ChildEnvironment.class)), turns, () -> {
            if (diskFull) {
                throw new IOException("disk is full");
            }
            saved.add("backup");
            return Path.of("before.zip");
        }, ImportSource.Limits.DEFAULT, indexed::incrementAndGet);
    }

    @Test
    void aReplacementNeedsTheTokenOfItsOwnTrialAndExportsTheAgentFirst() throws IOException {
        ImportService service = service(new Lines("a"), new Lines("b"));
        Path archive = Archives.of(directory, "a/new", "", ExportService.MANIFEST, LISTS_A);

        ImportReport trial = service.run(archive, new ImportRequest(true, true, null, Set.of()));
        assertEquals(List.of(), saved);
        assertEquals(List.of("extra"), trial.parts().getFirst().removed());
        assertNull(trial.backup());
        for (String confirm : new String[] { null, "", trial.token() + "0" }) {
            assertThrows(ImportRefusedException.class,
                    () -> service.run(archive, new ImportRequest(false, true, confirm, Set.of())));
        }
        Path another = Archives.of(directory, "a/newer", "", ExportService.MANIFEST, LISTS_A);
        assertThrows(ImportRefusedException.class,
                () -> service.run(another, new ImportRequest(false, true, trial.token(), Set.of())));
        assertEquals(List.of(), saved);

        ImportReport report = service.run(archive, new ImportRequest(false, true, trial.token(), Set.of()));

        assertEquals(List.of("backup", "a/new", "a without extra", "a finished"), saved,
                "a part the archive does not list keeps what it has");
        assertEquals("before.zip", report.backup());
        assertNull(report.token());
    }

    @Test
    void aReplacementWaitsForTheTurnAndStopsWithoutABackup() throws IOException {
        ImportService service = service(new Lines("a"));
        Path archive = Archives.of(directory, "a/new", "", ExportService.MANIFEST, LISTS_A);
        String token = service.run(archive, new ImportRequest(true, true, null, Set.of())).token();
        ImportRequest confirmed = new ImportRequest(false, true, token, Set.of());

        turns.exclusively("main", () -> assertThrows(ImportBusyException.class, () -> service.run(archive, confirmed)));
        diskFull = true;
        assertThrows(IOException.class, () -> service.run(archive, confirmed));

        assertEquals(List.of(), saved);
    }

    @Test
    void aPartThatWaitsToBeAskedForIsLeftAloneAndItsNameIsPartOfTheToken() throws IOException {
        ImportService service = service(new Lines("a"), new Lines("b", true));
        Path archive = Archives.of(directory, "a/new", "", "b/new", "");

        assertEquals(Set.of("b"), service.onlyWhenAsked());
        ImportReport without = service.run(archive, new ImportRequest(true, true, null, Set.of()));
        assertEquals(List.of("b"), without.notAsked());
        assertEquals(List.of(), without.ignored());
        assertEquals(List.of("a"), without.parts().stream().map(ImportReport.Part::name).toList());
        ImportReport with = service.run(archive, new ImportRequest(true, true, null, Set.of("b")));
        assertEquals(List.of("a", "b"), with.parts().stream().map(ImportReport.Part::name).toList());
        assertEquals(List.of(), with.notAsked());
        assertNotEquals(without.token(), with.token());
    }

    @Test
    void whatOnlyTheOwnerDecidesIsAskedAndNotCountedAsDone() throws IOException {
        ImportReport.Part part = run(false, "a/looser").parts().getFirst();

        assertEquals(List.of("asked"), saved);
        assertEquals(0, part.imported());
        assertEquals(List.of(new ImportReport.Note("looser", "you decide")), part.skipped());
    }

    @Test
    void theBackupHoldsTheConversationsAndOnlyItsOwnerReadsIt() throws IOException {
        ExportService export = mock(ExportService.class);
        doAnswer(call -> {
            call.<OutputStream> getArgument(0).write(1);
            return null;
        }).when(export).write(any(), eq(Set.of("conversations")));
        Path exports = directory.resolve("exports");

        Path file = new ImportBackup(export, exports).write();

        assertTrue(file.getFileName().toString().matches("before-import-\\d{8}-\\d{6}-\\d{3}\\.zip"));
        assertEquals(1, Files.size(file));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        doThrow(new IOException("disk is full")).when(export).write(any(), any());
        assertThrows(IOException.class, () -> new ImportBackup(export, exports).write());
        try (Stream<Path> files = Files.list(exports)) {
            assertEquals(List.of(file), files.toList(), "nothing half written stays");
        }
    }
}
