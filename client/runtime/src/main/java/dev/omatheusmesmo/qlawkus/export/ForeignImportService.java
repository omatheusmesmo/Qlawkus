package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.export.ForeignPreview.Item;
import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import dev.omatheusmesmo.qlawkus.skill.check.HiddenCharacters;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.logging.Log;

/**
 * Brings what another agent remembered to this one, statement by statement. The archive is read again for the import and
 * has to be the one that was shown, so nothing comes in that the owner did not see and pick.
 *
 * <p>
 * Another agent wrote the words, so every statement is an external fact, whoever picked it, and has no date: when it was
 * learned is not known, and the date of the import would make it win over what the owner told this agent before.
 */
@ApplicationScoped
public class ForeignImportService {

    static final String SOURCE = "import";

    private static final int MAX_ITEMS = 2_000;
    private static final int MAX_FILE_BYTES = 1 << 20;
    private static final int MAX_CHARS = 1_000;

    private final ImportService imports;
    private final FactStore facts;
    private final SecretRedactor redactor;

    @Inject
    ForeignImportService(ImportService imports, FactStore facts, SecretRedactor redactor) {
        this.imports = imports;
        this.facts = facts;
        this.redactor = redactor;
    }

    /**
     * Writes nothing.
     *
     * @throws ImportRefusedException when the archive cannot be read
     */
    public ForeignPreview preview(Path archive) throws IOException {
        String digest = HexFormat.of().formatHex(SafeArchive.digest(archive).digest());
        Set<String> known = facts.listAll().stream().map(FactView::id).collect(Collectors.toSet());
        List<Item> items = new ArrayList<>();
        List<Note> refused = new ArrayList<>();
        List<Note> leftOut = new ArrayList<>();
        try (SafeArchive source = SafeArchive.open(archive, ImportSource.Limits.DEFAULT)) {
            ForeignFiles files = ForeignFiles.in(source.names());
            Set<String> seen = new HashSet<>();
            for (String name : source.names()) {
                if (!files.isMemory(name)) {
                    leftOut.add(new Note(name, files.whyNot(name)));
                    continue;
                }
                byte[] content = source.read(name).orElseThrow();
                if (content.length > MAX_FILE_BYTES) {
                    leftOut.add(new Note(name, "it is larger than 1 MB"));
                    continue;
                }
                for (MarkdownFacts.Found found : MarkdownFacts.read(text(name, content))) {
                    String problem = problem(found.text());
                    String fact = FactChunker.factId(found.text());
                    if (problem != null) {
                        refused.add(new Note(ForeignPreview.place(name, found.line()), problem));
                    } else if (seen.add(fact)) {
                        items.add(new Item(FactChunker.factId(name + "\n" + found.text()), name, found.line(), found.text(),
                                known.contains(fact)));
                    }
                }
            }
        }
        if (items.size() > MAX_ITEMS) {
            throw new ImportRefusedException("The archive has " + items.size() + " statements and at most " + MAX_ITEMS
                    + " can be shown. Send fewer files.");
        }
        return new ForeignPreview(digest, items, refused, leftOut);
    }

    /**
     * @throws ImportRefusedException when something that was picked is not in the preview of this archive, before anything
     *         is written
     * @throws ImportBusyException while another import runs
     */
    public ForeignResult load(Path archive, ForeignSelection selection) throws IOException {
        return imports.alone(() -> {
            ForeignPreview preview = preview(archive);
            if (!preview.digest().equals(selection.digest())) {
                throw new ImportRefusedException("This archive is not the one that was shown. Ask for its preview first.");
            }
            Map<String, Item> shown = preview.items().stream().collect(Collectors.toMap(Item::id, Function.identity()));
            if (selection.ids().isEmpty()) {
                throw new ImportRefusedException("Pick at least one statement.");
            }
            if (!shown.keySet().containsAll(selection.ids())) {
                throw new ImportRefusedException("Something that was picked is not in the preview of this archive.");
            }
            return store(selection.ids().stream().distinct().map(shown::get).toList());
        });
    }

    private ForeignResult store(List<Item> picked) {
        int imported = 0;
        List<Note> failed = new ArrayList<>();
        List<Item> missing = picked.stream().filter(item -> !item.known()).toList();
        for (Item item : missing) {
            try {
                facts.store(item.text(), Map.of("source", SOURCE, FactOrigin.KEY, FactOrigin.EXTERNAL.value()));
                imported++;
            } catch (RuntimeException e) {
                failed.add(new Note(item.place(), imports.reason(e)));
            }
        }
        Log.infof("Imported %d facts of another agent, %d failed", imported, failed.size());
        return new ForeignResult(imported, picked.size() - missing.size(), failed, FactsImport.waiting(facts));
    }

    /** Why the statement cannot come in, or {@code null}. */
    private String problem(String text) {
        if (text.isEmpty()) {
            return "only an item of a list or a paragraph can become a fact";
        }
        if (text.length() > MAX_CHARS) {
            return "it has more than " + MAX_CHARS + " characters";
        }
        if (HiddenCharacters.isIn(text)) {
            return "it has characters that cannot be seen";
        }
        return redactor.redact(text).equals(text) ? null : "it looks like it has a secret in it";
    }

    private static String text(String name, byte[] content) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw new ImportRefusedException(name + " is not UTF-8 text.");
        }
    }
}
