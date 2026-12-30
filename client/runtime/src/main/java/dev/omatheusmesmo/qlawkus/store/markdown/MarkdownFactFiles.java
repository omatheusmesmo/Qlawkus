package dev.omatheusmesmo.qlawkus.store.markdown;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;

import com.fasterxml.jackson.annotation.JsonFormat;

import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactListing;
import io.quarkus.logging.Log;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * File operations for the markdown fact backend. Each fact is a {@code <root>/<id>.md} file with a
 * small YAML frontmatter ({@code source}, {@code createdAt}, ...) followed by the fact text as the
 * body. The id is the SHA-256 of the content (the MD5 up to 0.11.2), so identical facts deduplicate. A sibling
 * {@code .embeddings.json} caches the embedding vector per id, so restarts re-embed only changed
 * facts. A vector stored later is appended to {@code .embeddings.added.jsonl}, one JSON object per line, because
 * rewriting the whole cache for each new fact costs more the more facts there are. A vector is written as one
 * base64 string, Jackson's binary form of a {@code float[]}, because every boot reads all of them and a list of
 * decimal numbers takes more than twice as long; Jackson reads both forms without being told which. The files are the
 * source of truth; the cache is derived and safe to delete.
 */
public class MarkdownFactFiles {

    private static final String CACHE_FILE = ".embeddings.json";
    private static final String CACHE_ADDED_FILE = ".embeddings.added.jsonl";
    private static final String CACHE_MODEL_FILE = ".embeddings.model";
    private static final TypeReference<LinkedHashMap<String, float[]>> VECTORS = new TypeReference<>() {
    };
    private static final int CACHE_START_BYTES = 256;
    private static final String DELIMITER = "---";
    private final Path root;
    private final String cacheModel;
    private final ObjectMapper mapper;

    public MarkdownFactFiles(Path root, ObjectMapper mapper) {
        this(root, null, mapper);
    }

    /**
     * Keys the embedding cache on {@code cacheModel}, the embedding model's name. A cached vector is
     * only comparable with vectors from the model that produced it, even at the same dimension, so a
     * cache written by another model, or by a version that did not record one, is ignored and the
     * facts are re-embedded. A null model disables the name check. The store checks the vector length
     * against the configured dimension and keys each chunk by its text.
     */
    public MarkdownFactFiles(Path root, String cacheModel, ObjectMapper mapper) {
        this.mapper = mapper.rebuild()
                .withConfigOverride(float[].class,
                        vector -> vector.setFormat(JsonFormat.Value.forShape(JsonFormat.Shape.BINARY)))
                .build();
        this.root = root;
        this.cacheModel = cacheModel;
    }

    public record FactRecord(String id, String content, Map<String, String> metadata) {
    }

    public List<FactRecord> loadAll() {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<FactRecord> facts = new ArrayList<>();
        try (Stream<Path> files = Files.list(root)) {
            files.filter(p -> p.getFileName().toString().endsWith(".md"))
                    .forEach(p -> readFact(p, facts));
        } catch (IOException e) {
            Log.warnf(e, "Failed to list fact root %s", root);
        }
        return facts;
    }

    private void readFact(Path file, List<FactRecord> out) {
        String id = file.getFileName().toString().replaceFirst("\\.md$", "");
        try {
            out.add(read(id));
        } catch (UncheckedIOException e) {
            Log.warnf(e, "Failed to read fact %s", file);
        }
    }

    FactRecord read(String id) {
        try {
            Parsed parsed = parse(Files.readString(root.resolve(id + ".md"), StandardCharsets.UTF_8));
            return new FactRecord(id, parsed.body(), parsed.frontmatter());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read fact " + id, e);
        }
    }

    public boolean exists(String id) {
        return Files.isRegularFile(root.resolve(id + ".md"));
    }

    public void write(String id, String content, Map<String, String> metadata) {
        try {
            Files.createDirectories(root);
            Files.writeString(root.resolve(id + ".md"), render(content, metadata),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write fact " + id, e);
        }
    }

    /**
     * Writes a fact to a file that was not there, and returns its name. That is the hash of the text, unless a file of
     * that name exists: the owner can have edited it, so it holds another fact.
     */
    public String writeNew(String content, Map<String, String> metadata) {
        String hash = FactChunker.factHash(content);
        String name = exists(hash) ? UUID.randomUUID().toString() : hash;
        write(name, content, metadata);
        return name;
    }

    public boolean delete(String id) {
        try {
            return Files.deleteIfExists(root.resolve(id + ".md"));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to delete fact " + id, e);
        }
    }

    /** The files that hold the fact with this id. Their name says nothing: the owner can have edited what is in them. */
    public List<String> namesOf(String factId) {
        return loadAll().stream().filter(fact -> FactChunker.factId(fact.content()).equals(factId)).map(FactRecord::id)
                .toList();
    }

    /** The fact with this id, whatever the name of its file. */
    public Optional<FactRecord> find(String factId) {
        return namesOf(factId).stream().findFirst().map(this::read);
    }

    public List<String> listSources() {
        TreeSet<String> sources = new TreeSet<>();
        for (FactRecord fact : loadAll()) {
            String source = fact.metadata().get("source");
            if (source != null && !source.isBlank()) {
                sources.add(source);
            }
        }
        return new ArrayList<>(sources);
    }

    public Map<String, float[]> loadCache() {
        Path file = root.resolve(CACHE_FILE);
        Path added = root.resolve(CACHE_ADDED_FILE);
        Map<String, float[]> cache = new LinkedHashMap<>();
        if (!Files.isRegularFile(file) && !Files.isRegularFile(added)) {
            return cache;
        }
        if (writtenByAnotherModel()) {
            Log.infof("Embedding cache %s was not written by %s; re-embedding the facts", file, cacheModel);
            return cache;
        }
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                Map<String, float[]> saved = mapper.readValue(in, VECTORS);
                if (saved != null) {
                    cache.putAll(saved);
                }
            } catch (IOException | JacksonException e) {
                Log.warnf(e, "Failed to read embedding cache %s; will re-embed", file);
            }
        }
        if (Files.isRegularFile(added)) {
            try (BufferedReader lines = Files.newBufferedReader(added, StandardCharsets.UTF_8)) {
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    cache.putAll(mapper.readValue(line, VECTORS));
                }
            } catch (IOException | JacksonException e) {
                Log.warnf(e, "Failed to read the rest of embedding cache %s; will re-embed", added);
            }
        }
        return cache;
    }

    /** Whether an earlier release wrote the cache, with each vector as a list of decimal numbers. */
    public boolean cacheHasDecimalVectors() {
        Path file = root.resolve(CACHE_FILE);
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try (InputStream in = Files.newInputStream(file)) {
            String start = new String(in.readNBytes(CACHE_START_BYTES), StandardCharsets.UTF_8);
            return start.indexOf('[') >= 0;
        } catch (IOException e) {
            return false;
        }
    }

    /** Writes the whole cache, which absorbs the vectors added since the last time. */
    public void saveCache(Map<String, float[]> cache) {
        try {
            Files.createDirectories(root);
            Path file = root.resolve(CACHE_FILE);
            Path temp = root.resolve(CACHE_FILE + ".tmp");
            try (OutputStream out = Files.newOutputStream(temp)) {
                mapper.writeValue(out, cache);
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            if (cacheModel != null) {
                Files.writeString(root.resolve(CACHE_MODEL_FILE), cacheModel, StandardCharsets.UTF_8);
            }
            Files.deleteIfExists(root.resolve(CACHE_ADDED_FILE));
        } catch (IOException | JacksonException e) {
            Log.warnf(e, "Failed to write embedding cache");
        }
    }

    /**
     * Adds the vectors of one fact without reading or rewriting the ones already cached. A cache of another model
     * is replaced instead, so its vectors never end up next to these.
     */
    public void addToCache(Map<String, float[]> vectors) {
        if (writtenByAnotherModel()) {
            saveCache(vectors);
            return;
        }
        try {
            Files.writeString(root.resolve(CACHE_ADDED_FILE), mapper.writeValueAsString(vectors) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | JacksonException e) {
            Log.warnf(e, "Failed to add to the embedding cache");
        }
    }

    private boolean writtenByAnotherModel() {
        return cacheModel != null && !cacheModel.equals(readCacheModel());
    }

    private String readCacheModel() {
        Path file = root.resolve(CACHE_MODEL_FILE);
        try {
            return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8).strip() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private String render(String content, Map<String, String> metadata) {
        StringBuilder sb = new StringBuilder();
        sb.append(DELIMITER).append('\n');
        Map<String, String> frontmatter = new LinkedHashMap<>(metadata);
        frontmatter.putIfAbsent(FactListing.CREATED_AT, Instant.now().toString());
        frontmatter.forEach((key, value) -> sb.append(key).append(": ").append(value == null ? "" : value).append('\n'));
        sb.append(DELIMITER).append("\n\n");
        sb.append(content == null ? "" : content.strip()).append('\n');
        return sb.toString();
    }

    private record Parsed(Map<String, String> frontmatter, String body) {
    }

    private Parsed parse(String raw) {
        Map<String, String> frontmatter = new LinkedHashMap<>();
        String text = raw.strip();
        if (!text.startsWith(DELIMITER)) {
            return new Parsed(frontmatter, text);
        }
        int end = text.indexOf("\n" + DELIMITER, DELIMITER.length());
        if (end < 0) {
            return new Parsed(frontmatter, text);
        }
        String header = text.substring(DELIMITER.length(), end).strip();
        String body = text.substring(end + ("\n" + DELIMITER).length()).strip();
        for (String line : header.split("\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                frontmatter.put(line.substring(0, colon).strip(), line.substring(colon + 1).strip());
            }
        }
        return new Parsed(frontmatter, body);
    }

    public void verifyWritable() {
        WriteProbe.verify(root);
    }
}
