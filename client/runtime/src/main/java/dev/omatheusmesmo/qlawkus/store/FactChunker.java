package dev.omatheusmesmo.qlawkus.store;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.segment.TextSegment;

/**
 * Splits fact content into embedding-sized segments so a single fact never exceeds the embedding
 * model's token limit (for example 512 tokens for {@code nv-embedqa-e5-v5}). One fact becomes N
 * segments (N is 1 when it already fits); every segment carries the parent {@link #FACT_HASH} so
 * the stores deduplicate and reconcile at fact granularity, and segment 0 additionally carries the
 * whole {@link #FACT_TEXT} so the pgvector backend can reconstruct the fact when mirroring it back
 * to files. The split is character-based because the embedding model's tokenizer is not on the
 * classpath; the budget is a conservative proxy configured by {@code qlawkus.agent.facts.chunk-*}.
 */
public class FactChunker {

    /** SHA-256 of the whole fact content, shared by every segment of one fact: its stable identity. */
    public static final String FACT_HASH = "factHash";
    /** Zero-based position of this segment within its fact. */
    public static final String CHUNK_INDEX = "chunkIndex";
    /** Total number of segments the fact was split into. */
    public static final String CHUNK_COUNT = "chunkCount";
    /** The whole fact content, present only on segment 0, so files can be rebuilt from pgvector. */
    public static final String FACT_TEXT = "factText";

    private static final Pattern ID = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern EARLIER_ID = Pattern.compile("[0-9a-f]{32}");

    private final DocumentSplitter splitter;

    public FactChunker(int maxChars, int overlapChars) {
        this.splitter = DocumentSplitters.recursive(maxChars, overlapChars);
    }

    /** A single embedding segment: the text to embed and the metadata to store alongside it. */
    public record Chunk(String text, Map<String, String> metadata) {
    }

    /** SHA-256 of the whole content: the fact's stable identity across files and pgvector. */
    public static String factHash(String content) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /**
     * The id of a fact for the owner, the same in every store. It always comes from the text: a file can carry a name
     * of an earlier release or one the owner gave it, a row can carry no hash, and only files drop the space around it.
     */
    public static String factId(String content) {
        return factHash(content.strip());
    }

    /**
     * The id of the fact a stored segment belongs to. It is empty for a later part of a fact that a release up to
     * 0.11.2 split, whose hash is not the id and whose text is not the whole fact.
     */
    public static Optional<String> factIdOf(TextSegment segment) {
        Map<String, Object> metadata = segment.metadata().toMap();
        if (metadata.get(FACT_TEXT) != null) {
            return Optional.of(factId(metadata.get(FACT_TEXT).toString()));
        }
        if ("0".equals(Objects.toString(metadata.get(CHUNK_INDEX), "0"))) {
            return Optional.of(factId(segment.text()));
        }
        return Optional.ofNullable(metadata.get(FACT_HASH)).map(Object::toString).filter(ID.asMatchPredicate());
    }

    /**
     * Whether {@code id} was made from {@code text}, by this release or by one up to 0.11.2. Those used the MD5 of the
     * text, which is also what a name based {@link UUID} holds, apart from the six bits of its version and variant.
     */
    public static boolean isIdOf(String id, String text) {
        if (EARLIER_ID.matcher(id).matches()) {
            long high = HexFormat.fromHexDigitsToLong(id, 0, 16) & ~0xF000L | 0x3000L;
            long low = HexFormat.fromHexDigitsToLong(id, 16, 32) & ~(3L << 62) | 1L << 63;
            return new UUID(high, low).equals(UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)));
        }
        return id.equals(factHash(text));
    }

    /**
     * Splits {@code content} into embedding segments, each tagged with the shared {@code factHash},
     * its {@code chunkIndex}/{@code chunkCount}, and (segment 0 only) the whole {@code factText}. The
     * supplied {@code baseMetadata} (source, memoryId, ...) is copied onto every segment.
     */
    public List<Chunk> chunk(String content, Map<String, String> baseMetadata) {
        return chunk(factHash(content), content, baseMetadata);
    }

    /** Splits a fact that already has an identity, such as a file named by an earlier release. */
    public List<Chunk> chunk(String hash, String content, Map<String, String> baseMetadata) {
        List<String> texts = split(content);
        List<Chunk> chunks = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i++) {
            Map<String, String> metadata = new LinkedHashMap<>(baseMetadata);
            metadata.put(FACT_HASH, hash);
            metadata.put(CHUNK_INDEX, Integer.toString(i));
            metadata.put(CHUNK_COUNT, Integer.toString(texts.size()));
            if (i == 0) {
                metadata.put(FACT_TEXT, content);
            }
            chunks.add(new Chunk(texts.get(i), metadata));
        }
        return chunks;
    }

    private List<String> split(String content) {
        if (content == null || content.isBlank()) {
            return List.of(content == null ? "" : content);
        }
        List<TextSegment> segments = splitter.split(Document.from(content));
        if (segments.isEmpty()) {
            return List.of(content);
        }
        return segments.stream().map(TextSegment::text).toList();
    }
}
