package dev.omatheusmesmo.qlawkus.cognition;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.rag.content.Content;

/**
 * Which facts active memory showed the model for a turn. Their ids stay on the stored message of the owner as an
 * attribute, so they go when that message goes. Only the ids are kept: a copy of the text would outlive a fact the
 * owner had forgotten.
 */
public final class RecalledFacts {

    /** One text and not a list: the deserializer of quarkus-langchain4j fails on an array inside the attributes. */
    public static final String ATTRIBUTE = "qlawkus.recalled-facts";

    /** The metadata of a retrieved segment with the id of its fact, never shown to the model. */
    static final String FACT_ID = "factId";

    private static final String SEPARATOR = ",";

    private RecalledFacts() {
    }

    /** The ids of the facts these contents come from, in their order. Two parts of one fact are one id. */
    public static List<String> idsIn(List<Content> contents) {
        return contents.stream().map(content -> content.textSegment().metadata().getString(FACT_ID))
                .filter(Objects::nonNull).distinct().toList();
    }

    /** The ids of the facts that were recalled for this message. */
    public static List<String> of(UserMessage message) {
        return message.attributes().get(ATTRIBUTE) instanceof String ids ? List.of(ids.split(SEPARATOR)) : List.of();
    }

    static ChatMessage keepOn(ChatMessage message, List<Content> contents) {
        List<String> ids = idsIn(contents);
        if (ids.isEmpty() || !(message instanceof UserMessage user)) {
            return message;
        }
        Map<String, Object> attributes = new HashMap<>(user.attributes());
        attributes.put(ATTRIBUTE, String.join(SEPARATOR, ids));
        return user.toBuilder().attributes(attributes).build();
    }
}
