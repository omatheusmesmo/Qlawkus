package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageSerializer;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.markdown.SessionJson;
import tools.jackson.databind.json.JsonMapper;

/** The conversations of the owner with their messages. They hold what tools answered, so they are asked for by name. */
@ApplicationScoped
class ConversationsExport implements ExportPart {

    static final String NAME = "conversations";

    private final SessionStore sessions;
    private final WorkingMemoryStore messages;

    @Inject
    ConversationsExport(SessionStore sessions, WorkingMemoryStore messages) {
        this.sessions = sessions;
        this.messages = messages;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean onlyWhenAsked() {
        return true;
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        for (Session session : ofTheOwner(sessions).values()) {
            List<ChatMessage> window = messages.getMessages(session.id());
            if (window.isEmpty()) {
                continue;
            }
            String directory = URLEncoder.encode(session.id(), StandardCharsets.UTF_8);
            sink.json(directory + "/session.json", SessionJson.tree(session));
            sink.jsonLines(directory + "/messages.jsonl", window.stream().map(ChatMessageSerializer::messageToJson)
                    .map(JsonMapper.shared()::readTree).toList());
        }
    }

    /** The main conversations too, which are not recorded until something about them is saved. */
    static Map<String, Session> ofTheOwner(SessionStore sessions) {
        Map<String, Session> found = new LinkedHashMap<>();
        Stream.concat(Stream.of(ConversationId.SHARED, ConversationId.REST).flatMap(id -> sessions.find(id).stream()),
                sessions.list().stream())
                .filter(session -> session.kind() == SessionKind.MAIN || session.kind() == SessionKind.TASK)
                .forEach(session -> found.putIfAbsent(session.id(), session));
        return found;
    }
}
