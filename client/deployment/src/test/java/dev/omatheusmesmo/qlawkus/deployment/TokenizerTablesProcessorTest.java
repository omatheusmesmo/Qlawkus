package dev.omatheusmesmo.qlawkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Set;

import org.jboss.jandex.Index;
import org.jboss.jandex.IndexView;
import org.junit.jupiter.api.Test;

import com.knuddels.jtokkit.Encodings;

import dev.langchain4j.model.TokenCountEstimator;
import dev.langchain4j.model.openai.OpenAiTokenCountEstimator;
import io.quarkus.maven.dependency.ResolvedDependency;
import io.quarkus.maven.dependency.ResolvedDependencyBuilder;

/** Reads the real jar, because the names of the tables belong to the library. */
class TokenizerTablesProcessorTest {

    @Test
    void theTablesOfTheLibraryAreFoundAndNothingElse() throws Exception {
        assertEquals(Set.of(
                "com/knuddels/jtokkit/cl100k_base.tiktoken",
                "com/knuddels/jtokkit/o200k_base.tiktoken",
                "com/knuddels/jtokkit/p50k_base.tiktoken",
                "com/knuddels/jtokkit/r50k_base.tiktoken"), TokenizerTablesProcessor.tables(jtokkit()));
    }

    @Test
    void anApplicationThatCountsNoTokensNeedsNoTables() throws IOException {
        assertTrue(TokenizerTablesProcessor.unused(Index.of(CountsWithAnotherEstimator.class)));
    }

    @Test
    void theEstimatorItselfIsNotAUser() throws IOException {
        assertTrue(TokenizerTablesProcessor.unused(Index.of(OpenAiTokenCountEstimator.class, Encodings.class)));
    }

    @Test
    void anApplicationThatUsesTheOpenAiEstimatorKeepsTheTables() throws IOException {
        assertFalse(TokenizerTablesProcessor.unused(Index.of(CountsWithOpenAi.class)));
    }

    @Test
    void anApplicationThatUsesTheLibraryKeepsTheTables() throws IOException {
        IndexView index = Index.of(CountsWithTheLibrary.class);
        assertFalse(TokenizerTablesProcessor.unused(index));
    }

    private static ResolvedDependency jtokkit() throws URISyntaxException {
        return ResolvedDependencyBuilder.newInstance()
                .setGroupId("com.knuddels")
                .setArtifactId("jtokkit")
                .setVersion("test")
                .setResolvedPath(Path.of(Encodings.class.getProtectionDomain().getCodeSource().getLocation().toURI()))
                .setRuntimeCp()
                .build();
    }

    static class CountsWithAnotherEstimator {
        TokenCountEstimator estimator;
    }

    static class CountsWithOpenAi {
        TokenCountEstimator estimator() {
            return new OpenAiTokenCountEstimator("gpt-5-mini");
        }
    }

    static class CountsWithTheLibrary {
        Object registry() {
            return Encodings.newDefaultEncodingRegistry();
        }
    }
}
