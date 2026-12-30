package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.cognition.Soul;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSoulStore;

@ApplicationScoped
class PersonaExport implements ExportPart {

    private final SoulStore souls;

    @Inject
    PersonaExport(SoulStore souls) {
        this.souls = souls;
    }

    @Override
    public String name() {
        return "persona";
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        Soul soul = souls.load();
        if (soul != null) {
            sink.text("soul.md", MarkdownSoulStore.render(soul));
        }
    }
}
