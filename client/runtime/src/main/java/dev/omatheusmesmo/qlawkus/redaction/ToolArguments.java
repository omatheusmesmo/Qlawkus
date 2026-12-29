package dev.omatheusmesmo.qlawkus.redaction;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * Hides values in the arguments of an earlier tool call. They are read as JSON because a number that is replaced has to
 * become a string, or the provider refuses the request for arguments that are not JSON. A field may have any name, and
 * the name itself may be the value to hide.
 */
final class ToolArguments {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ToolArguments() {
    }

    static String hide(String arguments, RedactionSession session) {
        if (arguments == null || arguments.isBlank()) {
            return arguments;
        }
        JsonNode parsed;
        try {
            parsed = JSON.readTree(arguments);
        } catch (JacksonException notJson) {
            return session.redact(arguments);
        }
        JsonNode hidden = hide(parsed, session);
        return hidden.equals(parsed) ? arguments : JSON.writeValueAsString(hidden);
    }

    private static JsonNode hide(JsonNode node, RedactionSession session) {
        return switch (node) {
            case ObjectNode object -> {
                ObjectNode out = JSON.createObjectNode();
                object.forEachEntry((name, value) -> out.set(session.redact(name), hide(value, session)));
                yield out;
            }
            case ArrayNode array -> {
                ArrayNode out = JSON.createArrayNode();
                array.forEach(item -> out.add(hide(item, session)));
                yield out;
            }
            default -> scalar(node, session);
        };
    }

    private static JsonNode scalar(JsonNode node, RedactionSession session) {
        if (!node.isString() && !node.isNumber()) {
            return node;
        }
        String text = node.asString();
        String hidden = session.redact(text);
        return hidden.equals(text) ? node : StringNode.valueOf(hidden);
    }
}
