package dev.omatheusmesmo.qlawkus.export;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.cognition.Soul;
import dev.omatheusmesmo.qlawkus.export.ForeignPreview.PersonaItem;
import dev.omatheusmesmo.qlawkus.skill.check.HiddenCharacters;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSoulStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * The persona of another agent. It opens the prompt of every turn, so it is shown whole, and it never takes the place of a
 * persona that somebody wrote for this agent, which keeps its own name in any case.
 */
@ApplicationScoped
class ForeignPersona {

    private static final int MAX_CHARS = 8_000;

    private final SoulStore souls;
    private final SecretRedactor redactor;

    @Inject
    ForeignPersona(SoulStore souls, SecretRedactor redactor) {
        this.souls = souls;
        this.redactor = redactor;
    }

    PersonaItem item(String path, String text) {
        return new PersonaItem(FactChunker.factId(path + "\n" + text), path, text, isHere(text));
    }

    /** Why the persona cannot come in, or {@code null}. */
    String problem(String text) {
        if (text.isEmpty()) {
            return "it is empty";
        }
        if (text.length() > MAX_CHARS) {
            return "it has more than " + MAX_CHARS + " characters";
        }
        if (HiddenCharacters.isIn(text)) {
            return "it has characters that cannot be seen";
        }
        if (!redactor.redact(text).equals(text)) {
            return "it looks like it has a secret in it";
        }
        return isHere(text) || isHere(MarkdownSoulStore.initial().coreIdentity) ? null
                : "this agent has a persona of its own";
    }

    void save(PersonaItem picked) {
        Soul soul = current();
        soul.rewriteIdentity(picked.text());
        souls.save(soul);
    }

    private boolean isHere(String identity) {
        return PersonaImport.isSameText(current().coreIdentity, identity);
    }

    private Soul current() {
        Soul soul = souls.load();
        return soul == null ? MarkdownSoulStore.initial() : soul;
    }
}
