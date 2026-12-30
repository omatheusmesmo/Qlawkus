package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.time.Instant;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The facts without their vectors, and without the copies of journals that are kept only to be searched. */
@ApplicationScoped
class FactsExport implements ExportPart {

    private final FactStore facts;

    @Inject
    FactsExport(FactStore facts) {
        this.facts = facts;
    }

    @Override
    public String name() {
        return "facts";
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        sink.jsonLines("facts.jsonl", facts.listAll().stream()
                .filter(fact -> !MemorySource.EPISODIC_CONSOLIDATOR.value().equals(fact.source()))
                .map(FactsExport::document).toList());
    }

    /** Without the id, a hash of the text that would let someone check a guess at the secret masked in it. */
    private static JsonNode document(FactView fact) {
        return JsonMapper.shared().createObjectNode().put("text", fact.text()).put("source", fact.source())
                .put("origin", fact.origin())
                .put("savedAt", text(fact.savedAt())).put("validUntil", text(fact.validUntil()));
    }

    private static String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
