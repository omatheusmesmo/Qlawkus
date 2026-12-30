package dev.omatheusmesmo.qlawkus.agent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;

/**
 * Names one turn of a conversation, also after it ended. The id stays on the stored message that started the turn as an
 * attribute, which the model never sees, so a reply can be pointed at while its conversation still holds it.
 */
public final class TurnId {

    public static final String ATTRIBUTE = "qlawkus.turn";

    private static final Pattern FORM = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private TurnId() {
    }

    public static String next() {
        return UUID.randomUUID().toString();
    }

    public static boolean isValid(String id) {
        return id != null && FORM.matcher(id).matches();
    }

    /** The turn this message started, empty for a message stored before turns had an id. */
    public static Optional<String> of(UserMessage message) {
        return message.attributes().get(ATTRIBUTE) instanceof String id ? Optional.of(id) : Optional.empty();
    }

    public static ChatMessage keepOn(ChatMessage message, String id) {
        if (!(message instanceof UserMessage user)) {
            return message;
        }
        Map<String, Object> attributes = new HashMap<>(user.attributes());
        attributes.put(ATTRIBUTE, id);
        return user.toBuilder().attributes(attributes).build();
    }
}
