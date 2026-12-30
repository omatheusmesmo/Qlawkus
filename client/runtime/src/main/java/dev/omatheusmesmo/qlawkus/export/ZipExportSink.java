package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Writes the entries of one part. JSON is masked value by value, so that a mask never breaks a document. */
final class ZipExportSink implements ExportSink {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final ZipOutputStream zip;
    private final String directory;
    private final UnaryOperator<String> mask;
    private final List<String> masked = new ArrayList<>();
    private final List<String> leftOut = new ArrayList<>();
    private int entries;

    ZipExportSink(ZipOutputStream zip, String directory, UnaryOperator<String> mask) {
        this.zip = zip;
        this.directory = directory;
        this.mask = mask;
    }

    int entries() {
        return entries;
    }

    /** The entries in which something was masked. */
    List<String> masked() {
        return masked;
    }

    List<String> leftOut() {
        return leftOut;
    }

    @Override
    public void text(String path, String content) throws IOException {
        String safe = mask.apply(content);
        add(path, safe.getBytes(StandardCharsets.UTF_8), !safe.equals(content));
    }

    @Override
    public void json(String path, JsonNode content) throws IOException {
        JsonNode safe = masked(content);
        add(path, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(safe), !safe.equals(content));
    }

    @Override
    public void jsonLines(String path, List<? extends JsonNode> documents) throws IOException {
        if (documents.isEmpty()) {
            return;
        }
        StringBuilder lines = new StringBuilder();
        boolean changed = false;
        for (JsonNode document : documents) {
            JsonNode safe = masked(document);
            changed |= !safe.equals(document);
            lines.append(JSON.writeValueAsString(safe)).append('\n');
        }
        add(path, lines.toString().getBytes(StandardCharsets.UTF_8), changed);
    }

    @Override
    public void file(String path, byte[] content) throws IOException {
        Optional<String> text = decoded(content);
        if (text.isPresent()) {
            text(path, text.get());
            return;
        }
        String bytes = new String(content, StandardCharsets.ISO_8859_1);
        if (mask.apply(bytes).equals(bytes)) {
            add(path, content, false);
        } else {
            leftOut.add(directory + "/" + path);
        }
    }

    private void add(String path, byte[] content, boolean changed) throws IOException {
        String entry = directory + "/" + path;
        if (entry.contains("\\") || List.of(entry.split("/", -1)).stream().anyMatch(part -> part.isEmpty() || part.equals("..")
                || part.equals("."))) {
            leftOut.add(entry);
            return;
        }
        zip.putNextEntry(new ZipEntry(entry));
        zip.write(content);
        zip.closeEntry();
        entries++;
        if (changed) {
            masked.add(entry);
        }
    }

    private JsonNode masked(JsonNode node) {
        if (node instanceof ObjectNode object) {
            ObjectNode safe = JsonNodeFactory.instance.objectNode();
            object.properties().forEach(field -> safe.set(field.getKey(), masked(field.getValue())));
            return safe;
        }
        if (node instanceof ArrayNode array) {
            ArrayNode safe = JsonNodeFactory.instance.arrayNode();
            array.forEach(value -> safe.add(masked(value)));
            return safe;
        }
        return node.isString() ? JsonNodeFactory.instance.stringNode(mask.apply(node.asString())) : node;
    }

    private static Optional<String> decoded(byte[] content) {
        try {
            return Optional.of(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString());
        } catch (CharacterCodingException binary) {
            return Optional.empty();
        }
    }
}
