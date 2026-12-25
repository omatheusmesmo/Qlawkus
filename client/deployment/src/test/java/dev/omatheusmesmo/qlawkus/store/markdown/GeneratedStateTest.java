package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.omatheusmesmo.qlawkus.skill.MarkdownSkillFiles;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pins {@code scripts/perf/generate-state.py} to the formats the stores read: a state they skip or embed again
 * would measure something else than a grown agent.
 */
class GeneratedStateTest {

    private static final Path SCRIPT = Path.of("../../scripts/perf/generate-state.py");

    @TempDir
    Path home;

    @Test
    void everyStoreReadsWhatTheGeneratorWrites() throws IOException, InterruptedException {
        Path output = home.resolve("generator.log");
        int exit = new ProcessBuilder("python3", SCRIPT.toString(), home.toString(), "--facts", "120", "--journals",
                "5", "--skills", "4", "--sessions", "3", "--messages", "6", "--tasks", "2", "--dimensions", "8",
                "--embedding-model", "example-model")
                .redirectErrorStream(true).redirectOutput(output.toFile()).start().waitFor();
        assertEquals(0, exit, () -> read(output));
        Path root = home.resolve(".qlawkus");

        EmbeddingModel model = mock(EmbeddingModel.class);
        MarkdownFactStore facts = new MarkdownFactStore(root.resolve("facts").toString(), model, "example-model",
                JsonMapper.builder().build());
        facts.load();

        verify(model, never()).embed(anyString());
        assertEquals(125, facts.indexStatus().indexed());
        assertEquals(0.9f, new MarkdownFactFiles(root.resolve("facts"), JsonMapper.builder().build()).loadCache()
                .values().iterator().next()[0]);
        assertEquals(120, facts.listFacts(1000).size());
        assertEquals(5, new MarkdownEpisodicFiles(root.resolve("journals")).count());
        assertEquals(4, new MarkdownSkillFiles(List.of(root.resolve("skills"))).index().size());
        assertEquals(3, new MarkdownSessionStore(root.resolve("state/sessions")).list().size());
        assertEquals(6, new MarkdownWorkingMemoryFiles(root.resolve("working-memory"))
                .read("example-session-00001").size());
        assertEquals(2, new MarkdownScheduledTaskStore(root.resolve("state/scheduled-tasks")).loadAll().size());
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            return e.toString();
        }
    }
}
