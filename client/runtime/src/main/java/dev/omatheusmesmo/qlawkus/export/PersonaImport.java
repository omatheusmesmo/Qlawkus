package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.cognition.Soul;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSoulStore;

/** Without a replacement, the persona goes only to an agent that still has the one it was installed with. */
@ApplicationScoped
class PersonaImport implements ImportPart {

    private final SoulStore souls;

    @Inject
    PersonaImport(SoulStore souls) {
        this.souls = souls;
    }

    @Override
    public String name() {
        return "persona";
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries, ImportMode mode) throws IOException {
        Optional<Soul> archived = entries.text("soul.md").map(MarkdownSoulStore::parse);
        if (archived.isEmpty()) {
            return List.of();
        }
        Soul soul = archived.get();
        Soul current = souls.load();
        if (current != null && MarkdownSoulStore.render(current).equals(MarkdownSoulStore.render(soul))) {
            return List.of(ImportItem.unchanged("soul.md"));
        }
        if (mode == ImportMode.ADD && current != null && !isSamePerson(current, MarkdownSoulStore.initial())) {
            return List.of(ImportItem.skip("soul.md", "this agent has a persona of its own"));
        }
        return List.of(ImportItem.add("soul.md", () -> souls.save(soul)));
    }

    /** The current state changes while the agent works, so it says nothing about who wrote the persona. */
    private static boolean isSamePerson(Soul one, Soul other) {
        return isSameText(one.name, other.name) && isSameText(one.coreIdentity, other.coreIdentity);
    }

    /** Whether both say the same, however their lines are broken. */
    static boolean isSameText(String one, String other) {
        return words(one).equals(words(other));
    }

    private static String words(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }
}
