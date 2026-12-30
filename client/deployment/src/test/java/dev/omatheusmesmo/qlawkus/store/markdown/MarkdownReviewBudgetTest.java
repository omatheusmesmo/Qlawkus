package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.omatheusmesmo.qlawkus.store.DuplicateReview;
import tools.jackson.databind.json.JsonMapper;

class MarkdownReviewBudgetTest {

    private static EmbeddingModel directions() {
        return new EmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                return Response.from(segments.stream().map(segment -> {
                    double angle = Double.parseDouble(segment.text()) * 0.003;
                    return Embedding.from(new float[] { (float) Math.cos(angle), (float) Math.sin(angle) });
                }).toList());
            }

            @Override
            public int dimension() {
                return 2;
            }
        };
    }

    @Test
    void deletingAPairDoesNotSkipACloserMatchInTheNextGroup(@TempDir Path root) {
        var json = JsonMapper.builder().build();
        var files = new MarkdownFactFiles(root, json);
        // 708 facts span two groups. Removing one would let all remaining pairs fit in the first.
        for (int i = 1000; i < 1708; i++) {
            String text = switch (i) {
                case 1001 -> "1000.2";
                case 1003 -> "1002.4";
                case 1707 -> "1706";
                default -> Integer.toString(i);
            };
            files.write(Integer.toString(i), text, Map.of());
        }
        var store = new MarkdownFactStore(root.toString(), directions(), json);
        store.load();
        store.indexMissing();
        var first = new DuplicateReview(1, DuplicateReview.Position.START, (left, right) -> true);
        assertEquals(1, store.reviewDuplicates(0.000001, first));
        assertEquals(1, first.deferred());
        var second = new DuplicateReview(1, first.next(), (left, right) -> true);
        assertEquals(1, store.reviewDuplicates(0.000001, second));
        assertNotEquals(DuplicateReview.Position.START, second.next());
        var last = new DuplicateReview(1, second.next(), String::equals);
        assertEquals(1, store.reviewDuplicates(0.000001, last));
        assertEquals(DuplicateReview.Position.START, last.next());
    }

    @Test
    void aSparseScanResumesEvenWithoutCandidatesAndReachesALateDuplicate(@TempDir Path root) {
        var json = JsonMapper.builder().build();
        var files = new MarkdownFactFiles(root, json);
        for (int i = 1000; i < 1750; i++) {
            files.write(Integer.toString(i), Integer.toString(i), Map.of());
        }
        EmbeddingModel model = directions();
        var store = new MarkdownFactStore(root.toString(), model, json);
        store.load();
        store.indexMissing();
        var first = new DuplicateReview(256, DuplicateReview.Position.START, String::equals);
        assertEquals(0, store.reviewDuplicates(0.000001, first));
        assertEquals(0, first.judged());
        assertNotEquals(DuplicateReview.Position.START, first.next(), "resume beyond the comparison budget");

        files.write("1750", "1749", Map.of());
        files.write("1751", "1749", Map.of());
        var cursor = first.next();
        store = new MarkdownFactStore(root.toString(), model, json);
        store.load();
        store.indexMissing();
        var second = new DuplicateReview(1, cursor, (left, right) -> false);
        assertEquals(0, store.reviewDuplicates(0.000001, second));
        assertEquals(1, second.judged());
        assertEquals(2, second.deferred());

        var last = new DuplicateReview(256, second.next(), String::equals);
        assertEquals(1, store.reviewDuplicates(0.000001, last));
        assertEquals(1, last.judged());
        assertEquals(DuplicateReview.Position.START, last.next());
    }
}
