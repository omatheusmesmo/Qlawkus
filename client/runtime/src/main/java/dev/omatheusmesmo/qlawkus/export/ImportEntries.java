package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The entries of one part, by their path inside its directory. */
final class ImportEntries {

    private final ImportSource source;
    private final String directory;

    private ImportEntries(ImportSource source, String directory) {
        this.source = source;
        this.directory = directory;
    }

    static ImportEntries of(ImportSource source, String part) {
        return new ImportEntries(source, part + "/");
    }

    /** Every entry, by its whole path. */
    static ImportEntries all(ImportSource source) {
        return new ImportEntries(source, "");
    }

    List<String> names() {
        return source.names().stream().filter(name -> name.startsWith(directory))
                .map(name -> name.substring(directory.length())).toList();
    }

    Optional<byte[]> file(String path) throws IOException {
        return source.read(directory + path);
    }

    Optional<String> text(String path) throws IOException {
        return file(path).map(content -> new String(content, StandardCharsets.UTF_8));
    }

    Optional<JsonNode> json(String path) throws IOException {
        Optional<String> text = text(path);
        return text.isEmpty() ? Optional.empty() : Optional.of(parsed(text.get(), directory + path));
    }

    /** The documents of a file with one on each line, or none when there is no such file. */
    List<JsonNode> jsonLines(String path) throws IOException {
        List<JsonNode> documents = new ArrayList<>();
        int number = 0;
        for (String line : text(path).orElse("").split("\n")) {
            number++;
            if (!line.isBlank()) {
                documents.add(parsed(line, directory + path + " line " + number));
            }
        }
        return documents;
    }

    private static JsonNode parsed(String text, String where) {
        try {
            JsonNode node = JsonMapper.shared().readTree(text);
            if (node.isObject()) {
                return node;
            }
        } catch (JacksonException broken) {
            throw new ImportRefusedException(where + " is not JSON.");
        }
        throw new ImportRefusedException(where + " is not a JSON object.");
    }
}
