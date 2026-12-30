package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore.IndexStatus;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Releases up to 0.11.2 named a fact after the MD5 of its text. Those names are written out here, as those releases
 * left them on disk, so the test does not follow the code when the naming changes.
 */
class EarlierFactIdTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Map<String, String> REMEMBERED = Map.of("source", "remember-tool");
    private static final String FACT = "A dona da casa prefere café às três e meia";
    private static final String EARLIER_ID = "781e937d822e41a5e7601b89b493f046";
    private static final String CURRENT_ID = "0535c1494e68f6b2be2f84afd6bd56cd8cf0b53f667aaadb79b517b6586053d4";

    @TempDir
    Path root;

    @Test
    void aNewFactIsNamedAfterItsSha256() throws IOException {
        MarkdownFactStore store = open(new CountingModel());

        store.store(FACT, Map.of("source", "remember-tool"));

        assertEquals(List.of(CURRENT_ID + ".md"), factFiles());
    }

    @Test
    void anUpgradeKeepsEveryEarlierVectorWithoutCallingTheModel() throws IOException {
        earlierState();

        for (int boot = 0; boot < 2; boot++) {
            MarkdownFactStore store = open(new UnreachableModel());
            assertEquals(new IndexStatus(1, 1, 0, false, 0, null), store.indexStatus());
        }

        assertEquals(List.of(EARLIER_ID + ".md"), factFiles());
        assertTrue(new MarkdownFactFiles(root, JSON).loadCache().containsKey(EARLIER_ID + "#0"),
                "the previous release finds its vector after a rollback");
    }

    @Test
    void anEarlierFactIsNotSavedAgain() throws IOException {
        earlierState();
        CountingModel model = new CountingModel();
        MarkdownFactStore store = open(model);

        store.store(FACT, Map.of("source", "remember-tool"));

        assertEquals(List.of(EARLIER_ID + ".md"), factFiles());
        assertEquals(0, model.calls);
    }

    @Test
    void anEarlierFactLeftWithoutAVectorIsRetriedUnderItsOwnName() throws IOException {
        new MarkdownFactFiles(root, JSON).write(EARLIER_ID, FACT, REMEMBERED);
        SwitchableModel model = new SwitchableModel();
        MarkdownFactStore store = open(model);
        assertEquals(1, store.indexStatus().unindexed());

        model.up = true;
        store.store(FACT, Map.of("source", "remember-tool"));

        assertEquals(new IndexStatus(1, 1, 0, false, 0, null), store.indexStatus());
        assertEquals(List.of(EARLIER_ID + ".md"), factFiles());
    }

    @Test
    void aPurgedEarlierFactCanBeSavedAgainUnderTheNewName() throws IOException {
        earlierState();
        MarkdownFactStore store = open(new CountingModel());

        assertEquals(1, store.purgeBySource("remember-tool"));
        store.store(FACT, Map.of("source", "remember-tool"));

        assertEquals(List.of(CURRENT_ID + ".md"), factFiles());
    }

    @Test
    void anEarlierFileEditedByHandIsEmbeddedAgain() {
        earlierState();
        new MarkdownFactFiles(root, JSON).write(EARLIER_ID, "A dona da casa prefere chá às cinco", REMEMBERED);
        CountingModel model = new CountingModel();

        open(model);

        assertEquals(1, model.calls);
    }

    @Test
    void anIdNamesOnlyTheTextItWasMadeFrom() {
        assertTrue(FactChunker.isIdOf(CURRENT_ID, FACT));
        assertTrue(FactChunker.isIdOf(EARLIER_ID, FACT));
        assertFalse(FactChunker.isIdOf(EARLIER_ID, FACT + "."));
        assertFalse(FactChunker.isIdOf("a-file-named-by-the-owner-000000", FACT));
    }

    private void earlierState() {
        MarkdownFactFiles files = new MarkdownFactFiles(root, JSON);
        files.write(EARLIER_ID, FACT, REMEMBERED);
        files.saveCache(Map.of(EARLIER_ID + "#0", new float[] { 1f, 0f }));
    }

    private MarkdownFactStore open(EmbeddingModel model) {
        MarkdownFactStore store = new MarkdownFactStore(root.toString(), model, JSON);
        store.load();
        store.indexMissing();
        return store;
    }

    private List<String> factFiles() throws IOException {
        try (Stream<Path> files = Files.list(root)) {
            return files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".md")).sorted().toList();
        }
    }

    private static class CountingModel implements EmbeddingModel {
        int calls;

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            calls += segments.size();
            return Response.from(segments.stream().map(segment -> Embedding.from(new float[] { 1f, 0f })).toList());
        }

        @Override
        public int dimension() {
            return 2;
        }
    }

    private static final class UnreachableModel extends CountingModel {
        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            throw new IllegalStateException("the embedding provider is down");
        }
    }

    private static final class SwitchableModel extends CountingModel {
        boolean up;

        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            if (!up) {
                throw new IllegalStateException("the embedding provider is down");
            }
            return super.embedAll(segments);
        }
    }
}
