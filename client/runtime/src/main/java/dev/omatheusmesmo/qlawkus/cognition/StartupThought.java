package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.config.StartupConfig;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * One sentence in which the agent reflects on its state after a start. It is written when somebody first asks for
 * it and kept until the process ends, so a start costs no model call and a look costs at most one. The request
 * carries only the persona and the owner's profile: no tools, no conversation and no memory search.
 */
@ApplicationScoped
public class StartupThought {

    private static final String REQUEST = """
            You have just started. Reflect on your current state in one short sentence, in the first person, for your \
            owner to read. Use the owner's language when you know it. Answer with the sentence only.""";

    private final ChatModel model;
    private final SoulStore souls;
    private final UserProfileStore profiles;
    private final StartupConfig config;
    private final SecretRedactor redactor;

    private String thought;

    @Inject
    public StartupThought(ChatModel model, SoulStore souls, UserProfileStore profiles, StartupConfig config,
            SecretRedactor redactor) {
        this.model = model;
        this.souls = souls;
        this.profiles = profiles;
        this.config = config;
        this.redactor = redactor;
    }

    public boolean enabled() {
        return config.enabled();
    }

    /** The thought of this start, written on the first call. A failed attempt is not kept, so the next call tries again. */
    public synchronized String read() {
        if (thought == null) {
            thought = write();
        }
        return thought;
    }

    private String write() {
        UserProfile owner = profiles.load();
        Soul soul = souls.load();
        String persona = Stream.of(soul == null ? "" : soul.toSystemMessage(), owner == null ? "" : owner.toContextBlock())
                .filter(block -> !block.isEmpty()).collect(Collectors.joining("\n\n"));
        List<ChatMessage> messages = persona.isEmpty() ? List.of(UserMessage.from(REQUEST))
                : List.of(SystemMessage.from(persona), UserMessage.from(REQUEST));
        String answer = model.chat(messages).aiMessage().text();
        if (answer == null || answer.isBlank()) {
            throw new IllegalStateException("The model answered with no text.");
        }
        return FailureSummary.boundedLine(answer, redactor::redact);
    }
}
