package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.cognition.FactIndexJob;
import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.arc.All;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;

/**
 * Brings what an exported archive holds to this agent. Files and a database cannot change together, so a failure halfway
 * is not undone. Instead everything is read and compared before the first write, each item is known by what it is, and the
 * same import again finishes the rest. A replacement also exports the agent to a file first.
 */
@ApplicationScoped
public class ImportService {

    /** The folder under the state root for what an import needs on disk while it runs, and only then. */
    public static final String DIRECTORY = "imports";
    private static final int TOKEN_LENGTH = 12;

    /** Exports the agent before a replacement, and says to which file. */
    interface Backup {
        Path write() throws IOException;
    }

    /** What runs while no other import does. */
    interface Work<T> {
        T run() throws IOException;
    }

    private final List<ImportPart> parts;
    private final SecretRedactor redactor;
    private final ConversationTurnGate turns;
    private final Backup backup;
    private final ImportSource.Limits limits;
    private final Runnable index;
    private final AtomicBoolean running = new AtomicBoolean();

    @Inject
    ImportService(@All List<ImportPart> parts, SecretRedactor redactor, ConversationTurnGate turns, ImportBackup backup,
            FactIndexJob index) {
        this(parts, redactor, turns, backup::write, ImportSource.Limits.DEFAULT, index::runSoon);
    }

    ImportService(List<ImportPart> parts, SecretRedactor redactor, ConversationTurnGate turns, Backup backup,
            ImportSource.Limits limits, Runnable index) {
        this.parts = parts.stream().sorted(Comparator.comparing(ImportPart::name)).toList();
        this.redactor = redactor;
        this.turns = turns;
        this.backup = backup;
        this.limits = limits;
        this.index = index;
    }

    /** The parts that are left alone unless they are named. */
    public Set<String> onlyWhenAsked() {
        return parts.stream().filter(ImportPart::onlyWhenAsked).map(ImportPart::name).collect(Collectors.toSet());
    }

    /**
     * @throws ImportRefusedException when the archive cannot be imported, before anything is written
     * @throws ImportBusyException while another import runs, or a turn that a replacement would get in the way of
     */
    public ImportReport run(Path archive, ImportRequest request) throws IOException {
        return alone(() -> importFrom(archive, request));
    }

    /**
     * One import at a time, wherever what it brings comes from. The facts it kept get their embeddings after it, in the
     * background, also when it stopped halfway.
     */
    <T> T alone(Work<T> work) throws IOException {
        if (!running.compareAndSet(false, true)) {
            throw new ImportBusyException("Another import is running.");
        }
        try {
            return work.run();
        } finally {
            running.set(false);
            index.run();
        }
    }

    private ImportReport importFrom(Path archive, ImportRequest request) throws IOException {
        try (ImportSource source = ImportSource.open(archive, limits)) {
            String token = request.replace() ? token(archive, request.included()) : null;
            checkConfirmed(request, token);
            Map<ImportPart, List<ImportItem>> plan = plan(source, request);
            String saved = request.replace() && !request.dryRun() ? backup.write().toString() : null;
            List<ImportReport.Part> done = new ArrayList<>();
            plan.forEach((part, items) -> done.add(apply(part, items, request.dryRun())));
            ImportReport report = new ImportReport(request.dryRun(), request.dryRun() ? token : null, saved, done,
                    notAsked(source, request), ignored(source), texts(source.manifest().path("masked")),
                    texts(source.manifest().path("leftOut")));
            Log.infof("%s an archive: %d items imported, %d removed, %d failed", request.dryRun() ? "Tried" : "Imported",
                    done.stream().mapToInt(ImportReport.Part::imported).sum(),
                    done.stream().mapToInt(part -> part.removed().size()).sum(),
                    done.stream().mapToInt(part -> part.failed().size()).sum());
            return report;
        }
    }

    private void checkConfirmed(ImportRequest request, String token) {
        if (!request.replace() || request.dryRun()) {
            return;
        }
        if (!token.equals(request.confirm())) {
            throw new ImportRefusedException("A replacement removes what the archive does not have. Try it first with "
                    + "dryRun=true, and send the token of that answer as confirm.");
        }
        if (turns.busy()) {
            throw new ImportBusyException("The agent is answering. Try again when it is done.");
        }
    }

    /** Bound to the archive and to the parts, so that it confirms only what the trial showed. */
    private static String token(Path archive, Set<String> included) throws IOException {
        MessageDigest digest = SafeArchive.digest(archive);
        digest.update(String.join(",", new TreeSet<>(included)).getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest.digest()).substring(0, TOKEN_LENGTH);
    }

    /** Only a part the archive says it has is replaced, or one from an older release would empty the newer parts. */
    private Map<ImportPart, List<ImportItem>> plan(ImportSource source, ImportRequest request) throws IOException {
        Set<String> written = source.manifest().path("parts").valueStream().map(part -> part.path("name").asString(""))
                .collect(Collectors.toSet());
        Map<ImportPart, List<ImportItem>> plan = new LinkedHashMap<>();
        for (ImportPart part : parts) {
            if (part.onlyWhenAsked() && !request.included().contains(part.name())) {
                continue;
            }
            ImportMode mode = request.replace() && written.contains(part.name()) ? ImportMode.REPLACE : ImportMode.ADD;
            plan.put(part, part.plan(ImportEntries.of(source, part.name()), mode));
        }
        return plan;
    }

    private ImportReport.Part apply(ImportPart part, List<ImportItem> items, boolean dryRun) {
        int imported = 0;
        int unchanged = 0;
        List<String> removed = new ArrayList<>();
        List<Note> skipped = new ArrayList<>();
        List<Note> failed = new ArrayList<>();
        for (ImportItem item : items) {
            try {
                if (item.change() != null && !dryRun) {
                    item.change().run();
                }
                if (item.skipped() != null) {
                    skipped.add(new Note(item.name(), item.skipped()));
                } else if (item.change() == null) {
                    unchanged++;
                } else if (item.removes()) {
                    removed.add(item.name());
                } else {
                    imported++;
                }
            } catch (RuntimeException e) {
                failed.add(new Note(item.name(), reason(e)));
            }
        }
        List<String> notes = new ArrayList<>();
        items.stream().filter(item -> item.note() != null).forEach(item -> notes.add(item.name() + ": " + item.note()));
        if (!dryRun && imported > 0) {
            try {
                notes.addAll(part.finish());
            } catch (RuntimeException e) {
                failed.add(new Note(part.name(), reason(e)));
            }
        }
        return new ImportReport.Part(part.name(), imported, unchanged, removed, skipped, failed, notes);
    }

    String reason(RuntimeException failure) {
        FailureSummary summary = FailureSummary.of(failure, redactor::redact);
        return summary.error() + ": " + summary.cause();
    }

    private List<String> notAsked(ImportSource source, ImportRequest request) {
        return parts.stream().filter(part -> part.onlyWhenAsked() && !request.included().contains(part.name()))
                .map(ImportPart::name).filter(name -> source.names().stream().anyMatch(entry -> entry.startsWith(name + "/")))
                .toList();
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
