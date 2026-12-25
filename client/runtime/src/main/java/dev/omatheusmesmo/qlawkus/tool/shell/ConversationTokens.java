package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.session.SessionIds;

/**
 * Maps the per-command token the shell exports to the conversation its command ran for, so the GitHub broker can
 * attribute a created item without a conversation id ever entering a command line. A token is random and issued by
 * the program for one command; the oldest tokens are forgotten beyond {@link #MAX_TOKENS}. A command can read or
 * rewrite the variable, so the attribution is a hint for the owner's record, never a credential.
 */
@ApplicationScoped
public class ConversationTokens {

    public static final String VARIABLE = "QLAWKUS_CONVERSATION_TOKEN";
    static final int MAX_TOKENS = 512;

    private final Map<String, String> conversations = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(16, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_TOKENS;
                }
            });

    /** A new random token, not yet bound to a conversation. */
    public String newToken() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** Binds {@code token} to {@code memoryId}; a conversation without a storable id is not bound at all. */
    public void bind(String token, String memoryId) {
        if (token == null || memoryId == null || !SessionIds.isStorable(memoryId)) {
            return;
        }
        conversations.put(token, memoryId);
    }

    /** The conversation a token was issued for, or empty for an unknown or missing token. */
    public Optional<String> conversationOf(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(conversations.get(token));
    }

    /** The shell statement that exports the variable for one command. */
    public static String exportStatement(String token) {
        return "export " + VARIABLE + "='" + token + "'; ";
    }
}
