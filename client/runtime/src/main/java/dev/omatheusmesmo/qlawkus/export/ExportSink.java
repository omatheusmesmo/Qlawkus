package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * The only way into an exported archive. Everything written here has the secrets of this instance masked, so a part
 * hands over what it read as it is. Paths are relative to the directory of the part.
 */
public interface ExportSink {

    void text(String path, String content) throws IOException;

    void json(String path, JsonNode content) throws IOException;

    /** One JSON document on each line. Writes nothing when there are none. */
    void jsonLines(String path, List<? extends JsonNode> documents) throws IOException;

    /** A file of any kind. One that is not text and holds a secret is left out. */
    void file(String path, byte[] content) throws IOException;
}
