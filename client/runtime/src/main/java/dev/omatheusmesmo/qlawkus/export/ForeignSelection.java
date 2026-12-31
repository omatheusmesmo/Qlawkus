package dev.omatheusmesmo.qlawkus.export;

import java.util.List;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The statements and the skills the owner picked from a {@link ForeignPreview}, by its digest and their ids. */
public record ForeignSelection(String digest, List<String> ids) {

    /**
     * @throws ImportRefusedException when it is not a selection
     */
    public static ForeignSelection of(String json) {
        try {
            JsonNode selection = JsonMapper.shared().readTree(json);
            JsonNode ids = selection.path("ids");
            if (selection.path("digest").isString() && ids.isArray() && ids.valueStream().allMatch(JsonNode::isString)) {
                return new ForeignSelection(selection.path("digest").asString(),
                        ids.valueStream().map(JsonNode::asString).toList());
            }
        } catch (JacksonException broken) {
            throw refused();
        }
        throw refused();
    }

    private static ImportRefusedException refused() {
        return new ImportRefusedException(
                "The selection has to be JSON with the digest of the preview and the ids you picked.");
    }
}
