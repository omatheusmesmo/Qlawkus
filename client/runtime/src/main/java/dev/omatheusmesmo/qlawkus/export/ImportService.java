package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.arc.All;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;

/**
 * Adds what an exported archive holds to this agent. Files and a database cannot change together, so a failure halfway is
 * not undone. Instead everything is read and compared before the first write, each item is known by what it is, and the
 * same import again finishes the rest.
 */
@ApplicationScoped
public class ImportService {

    /** The folder under the state root for what an import needs on disk while it runs, and only then. */
    public static final String DIRECTORY = "imports";

    private final List<ImportPart> parts;
    private final SecretRedactor redactor;
    private final ImportSource.Limits limits;
    private final AtomicBoolean running = new AtomicBoolean();

    @Inject
    ImportService(@All List<ImportPart> parts, SecretRedactor redactor) {
        this(parts, redactor, ImportSource.Limits.DEFAULT);
    }

    ImportService(List<ImportPart> parts, SecretRedactor redactor, ImportSource.Limits limits) {
        this.parts = parts.stream().sorted(Comparator.comparing(ImportPart::name)).toList();
        this.redactor = redactor;
        this.limits = limits;
    }

    /**
     * @param dryRun only says what would happen
     * @throws ImportRefusedException when the archive cannot be imported, before anything is written
     * @throws ImportBusyException while another import runs
     */
    public ImportReport run(Path archive, boolean dryRun) throws IOException {
        if (!running.compareAndSet(false, true)) {
            throw new ImportBusyException();
        }
        try (ImportSource source = ImportSource.open(archive, limits)) {
            Map<ImportPart, List<ImportItem>> plan = new LinkedHashMap<>();
            for (ImportPart part : parts) {
                plan.put(part, part.plan(ImportEntries.of(source, part.name())));
            }
            List<ImportReport.Part> done = new ArrayList<>();
            plan.forEach((part, items) -> done.add(apply(part, items, dryRun)));
            ImportReport report = new ImportReport(dryRun, done, ignored(source), texts(source.manifest().path("masked")),
                    texts(source.manifest().path("leftOut")));
            Log.infof("%s an archive: %d items imported, %d failed", dryRun ? "Tried" : "Imported",
                    done.stream().mapToInt(ImportReport.Part::imported).sum(),
                    done.stream().mapToInt(part -> part.failed().size()).sum());
            return report;
        } finally {
            running.set(false);
        }
    }

    private ImportReport.Part apply(ImportPart part, List<ImportItem> items, boolean dryRun) {
        int imported = 0;
        int unchanged = 0;
        List<Note> skipped = new ArrayList<>();
        List<Note> failed = new ArrayList<>();
        for (ImportItem item : items) {
            if (item.skipped() != null) {
                skipped.add(new Note(item.name(), item.skipped()));
            } else if (item.save() == null) {
                unchanged++;
            } else {
                try {
                    if (!dryRun) {
                        item.save().run();
                    }
                    imported++;
                } catch (RuntimeException e) {
                    failed.add(new Note(item.name(), reason(e)));
                }
            }
        }
        List<String> notes = List.of();
        if (!dryRun && imported > 0) {
            try {
                notes = part.finish();
            } catch (RuntimeException e) {
                failed.add(new Note(part.name(), reason(e)));
            }
        }
        return new ImportReport.Part(part.name(), imported, unchanged, skipped, failed, notes);
    }

    private String reason(RuntimeException failure) {
        FailureSummary summary = FailureSummary.of(failure, redactor::redact);
        return summary.error() + ": " + summary.cause();
    }

    private List<String> ignored(ImportSource source) {
        List<String> known = parts.stream().map(part -> part.name() + "/").toList();
        return source.names().stream()
                .filter(name -> !name.equals(ExportService.MANIFEST) && known.stream().noneMatch(name::startsWith)).toList();
    }

    private static List<String> texts(JsonNode array) {
        return array.valueStream().filter(JsonNode::isString).map(JsonNode::asString).toList();
    }
}
