package dev.omatheusmesmo.qlawkus.store;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageSerializer;
import dev.langchain4j.data.message.ChatMessageType;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** JSON shared by the working-memory backends. */
public final class ChatMessageJson {

    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private ChatMessageJson() {
    }

    public static String serialize(ChatMessage message) {
        return withType(ChatMessageSerializer.messageToJson(message), message.type());
    }

    /** Supplies the discriminator when LangChain4j's native writer omitted it. */
    public static String withType(String json, ChatMessageType type) {
        try {
            var node = (ObjectNode) JSON.readTree(json);
            return node.hasNonNull("type") ? json : node.put("type", type.name()).toString();
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot read the chat message payload", e);
        }
    }
}
