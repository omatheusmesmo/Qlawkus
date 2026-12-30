package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import tools.jackson.databind.JsonNode;

/** Facts are known by their text, so one that is here already stays as it is. */
@ApplicationScoped
class FactsImport implements ImportPart {

    private static final String FILE = "facts.jsonl";
    private static final Set<String> COPIES = Set.of(MemorySource.EPISODIC_CONSOLIDATOR.value(),
            MemorySource.TRANSCRIPT.value());

    private final FactStore facts;

    @Inject
    FactsImport(FactStore facts) {
        this.facts = facts;
    }

    @Override
    public String name() {
        return "facts";
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries) throws IOException {
        List<JsonNode> documents = entries.jsonLines(FILE);
        if (documents.isEmpty()) {
            return List.of();
        }
        Instant now = Instant.now();
        Set<String> known = new HashSet<>();
        facts.listAll().stream().map(FactView::id).forEach(known::add);
        List<ImportItem> items = new ArrayList<>();
        for (JsonNode document : documents) {
            items.add(item(document, "line " + (items.size() + 1), known, now));
        }
        return items;
    }

    private ImportItem item(JsonNode document, String line, Set<String> known, Instant now) {
        String text = document.path("text").asString("").strip();
        String source = document.path("source").asString("");
        if (text.isEmpty()) {
            return ImportItem.skip(line, "it has no text");
        }
        if (COPIES.contains(source)) {
            return ImportItem.skip(line, "it is a copy of a journal or a conversation");
        }
        Optional<Instant> validUntil = instant(document.path("validUntil"));
        if (validUntil.isPresent() && !validUntil.get().isAfter(now)) {
            return ImportItem.skip(line, "it has expired");
        }
        if (!known.add(FactChunker.factId(text))) {
            return ImportItem.unchanged(line);
        }
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("source", source.isBlank() ? "import" : source);
        metadata.put(FactOrigin.KEY, FactOrigin.parse(document.path("origin").asString(null), FactOrigin.EXTERNAL).value());
        instant(document.path("savedAt")).filter(at -> !at.isAfter(now))
                .ifPresent(at -> metadata.put(FactStore.STORED_AT, at.toString()));
        validUntil.ifPresent(at -> metadata.put(FactExpiry.KEY, FactExpiry.stamp(at)));
        return ImportItem.add(line, () -> facts.store(text, metadata));
    }

    @Override
    public List<String> finish() {
        long waiting = facts.indexStatus().unindexed();
        return waiting == 0 ? List.of()
                : List.of(waiting + " facts are saved and wait for the embedding model, so a search does not find them yet");
    }

    private static Optional<Instant> instant(JsonNode node) {
        try {
            return node.isString() ? Optional.of(Instant.parse(node.asString())) : Optional.empty();
        } catch (DateTimeException unreadable) {
            return Optional.empty();
        }
    }
}
