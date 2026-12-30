package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.SystemMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.markdown.SessionJson;
import tools.jackson.databind.JsonNode;

/**
 * The conversations of the owner. The messages are appended as ones that complete no turn, or the agent would learn from
 * them a second time. The system message stays out: this agent writes its own.
 */
@ApplicationScoped
class ConversationsImport implements ImportPart {

    private static final String SESSION = "/session.json";

    private final SessionStore sessions;
    private final WorkingMemoryStore messages;
    private final ConversationTurnGate turns;

    @Inject
    ConversationsImport(SessionStore sessions, WorkingMemoryStore messages, ConversationTurnGate turns) {
        this.sessions = sessions;
        this.messages = messages;
        this.turns = turns;
    }

    @Override
    public String name() {
        return ConversationsExport.NAME;
    }

    @Override
    public boolean onlyWhenAsked() {
        return true;
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries, ImportMode mode) throws IOException {
        List<ImportItem> items = new ArrayList<>();
        Set<String> archived = new HashSet<>();
        for (String file : entries.names()) {
            if (file.endsWith(SESSION)) {
                String directory = file.substring(0, file.length() - SESSION.length());
                archived.add(decoded(directory));
                items.add(item(directory, entries, mode));
            }
        }
        if (mode == ImportMode.REPLACE) {
            ConversationsExport.ofTheOwner(sessions).keySet().stream()
                    .filter(id -> !archived.contains(id) && !messages.getMessages(id).isEmpty())
                    .forEach(id -> items.add(ImportItem.remove(id, () -> alone(id, () -> forget(id)))));
        }
        return items;
    }

    private ImportItem item(String directory, ImportEntries entries, ImportMode mode) throws IOException {
        JsonNode document = entries.json(directory + SESSION).orElseThrow();
        Session session;
        try {
            session = SessionJson.read(document);
        } catch (IllegalArgumentException | DateTimeException e) {
            return ImportItem.skip(directory, "it is not a conversation this release can read");
        }
        String id = session.id();
        if (!id.equals(decoded(directory)) || !isOfTheOwner(session)) {
            return ImportItem.skip(directory, "it is not a conversation of the owner");
        }
        List<ChatMessage> window;
        try {
            window = withoutSystem(entries.jsonLines(directory + "/messages.jsonl").stream()
                    .map(line -> ChatMessageDeserializer.messageFromJson(line.toString())).toList());
        } catch (ImportRefusedException e) {
            throw e;
        } catch (RuntimeException e) {
            return ImportItem.skip(id, "it has a message this release cannot read");
        }
        if (window.isEmpty()) {
            return ImportItem.skip(id, "it has no messages");
        }
        List<ChatMessage> here = messages.getMessages(id);
        if (texts(withoutSystem(here)).equals(texts(window))) {
            return ImportItem.unchanged(id);
        }
        if (mode == ImportMode.ADD && !here.isEmpty()) {
            return ImportItem.skip(id, "this conversation has other messages here");
        }
        return ImportItem.add(id, () -> alone(id, () -> {
            forget(id);
            save(session, window);
        }));
    }

    /** The messages last: once they are there, the same import again takes the conversation for done. */
    private void save(Session session, List<ChatMessage> window) {
        if (!session.updatedAt().equals(Instant.EPOCH)) {
            sessions.save(session);
        }
        messages.appendMessages(session.id(), window, false);
    }

    private void forget(String id) {
        messages.deleteMessages(id);
        sessions.forgetRecorded(id);
    }

    private void alone(String id, Runnable work) {
        turns.exclusively(id, () -> {
            work.run();
            return id;
        });
    }

    private static boolean isOfTheOwner(Session session) {
        return (session.kind() == SessionKind.MAIN || session.kind() == SessionKind.TASK)
                && !ConversationId.isUnattended(session.id()) && !ConversationId.isArchived(session.id())
                && !ConversationId.SYSTEM.equals(session.id());
    }

    private static List<ChatMessage> withoutSystem(List<ChatMessage> window) {
        return window.stream().filter(message -> !(message instanceof SystemMessage)).toList();
    }

    private static List<String> texts(List<ChatMessage> window) {
        return window.stream().map(ChatMessageJson::serialize).toList();
    }

    private static String decoded(String directory) {
        try {
            return URLDecoder.decode(directory, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return directory;
        }
    }
}
