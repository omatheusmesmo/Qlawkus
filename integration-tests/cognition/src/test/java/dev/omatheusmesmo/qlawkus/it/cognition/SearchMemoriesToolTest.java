package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.omatheusmesmo.qlawkus.cognition.SearchMemoriesTool;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import dev.omatheusmesmo.qlawkus.testing.QlawkusTestUtils;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class SearchMemoriesToolTest {

    WireMock wiremock;

    @Inject
    SearchMemoriesTool searchMemoriesTool;

    @Inject
    EmbeddingModel embeddingModel;

    @Inject
    EmbeddingStore<TextSegment> embeddingStore;

    @Inject
    EmbeddingRepository embeddingRepository;

    static final String[] FACTS = {
            "User prefers Vim over VS Code for editing",
            "User codes in Rust and dislikes Java verbosity",
            "User works with Kubernetes and Docker for deployment",
            "User prefers dark theme in IDE",
            "User's name is Matheus",
            "User likes minimal design and clean architecture",
            "User deploys on Fridays is forbidden at their company",
            "User prefers constructor injection over field injection",
            "User uses Quarkus framework for backend services",
            "User dislikes var keyword in Java"
    };

    @BeforeAll
    static void checkFacts() {
        assert FACTS.length == 10;
    }

    @AfterEach
    @Transactional
    void cleanup() {
        embeddingRepository.deleteAll();
    }

    void seedFacts() {
        Metadata metadata = new Metadata();
        metadata.put("source", "semantic-extractor");
        for (String fact : FACTS) {
            TextSegment seg = TextSegment.from(fact, metadata);
            embeddingStore.add(embeddingModel.embed(seg).content(), seg);
        }
    }

    @BeforeEach
    void stubTheModel() {
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
    }

    @Test
    void searchMemories_returnsRelevantFactsForEditorQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("code editor preference");
        assertFalse(results.isEmpty());
        assertTrue(results.stream().anyMatch(f -> f.toLowerCase().contains("vim")));
    }

    @Test
    void searchMemories_saysWhenAFactWasSaved() {
        TextSegment fact = TextSegment.from("User's dentist is in room 34",
                new Metadata().put("source", "remember-tool").put("stored_at", "2026-03-02T09:00:00Z"));
        embeddingStore.add(embeddingModel.embed(fact).content(), fact);

        List<String> results = searchMemoriesTool.searchMemories("User's dentist is in room 34");

        assertTrue(results.contains("User's dentist is in room 34 (saved 2026-03-02T09:00:00Z)"), results.toString());
    }

    @Test
    void searchMemories_findsAFactByItsWordsWhileTheEmbeddingModelIsDown() {
        for (String day : List.of("01", "02", "03")) {
            TextSegment fact = TextSegment.from("User's dentist said " + day, new Metadata().put("source", "remember-tool")
                    .put("stored_at", "2026-03-" + day + "T09:00:00Z"));
            embeddingStore.add(embeddingModel.embed(fact).content(), fact);
        }
        seedFacts();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).atPriority(1)
                .willReturn(WireMock.badRequest().withBody("{\"detail\":\"DEGRADED function cannot be invoked\"}")));

        List<String> results = searchMemoriesTool.searchMemories("what did my dentist say?");

        assertEquals(List.of("User's dentist said 03 (saved 2026-03-03T09:00:00Z)",
                "User's dentist said 02 (saved 2026-03-02T09:00:00Z)",
                "User's dentist said 01 (saved 2026-03-01T09:00:00Z)"), results.subList(0, 3));
    }

    @Test
    void searchMemories_returnsRelevantFactsForLanguageQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("programming language Rust");
        assertFalse(results.isEmpty());
    }

    @Test
    void searchMemories_returnsRelevantFactsForDeploymentQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("deployment policy Friday restriction");
        assertFalse(results.isEmpty());
        assertTrue(results.stream().anyMatch(f -> f.toLowerCase().contains("friday") || f.toLowerCase().contains("deploy")));
    }

    @Test
    void searchMemories_returnsRelevantFactsForThemeQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("IDE appearance settings");
        assertFalse(results.isEmpty());
        assertTrue(results.stream().anyMatch(f -> f.toLowerCase().contains("dark theme")));
    }

    @Test
    void searchMemories_returnsRelevantFactsForNameQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("what is my name");
        assertFalse(results.isEmpty());
        assertTrue(results.stream().anyMatch(f -> f.toLowerCase().contains("matheus")));
    }

    @Test
    void searchMemories_returnsRelevantFactsForFrameworkQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("backend framework choice");
        assertFalse(results.isEmpty());
        assertTrue(results.stream().anyMatch(f -> f.toLowerCase().contains("quarkus")));
    }

    @Test
    void searchMemories_returnsRelevantFactsForVarKeywordQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("Java variable declarations");
        assertFalse(results.isEmpty());
        assertTrue(results.stream().anyMatch(f -> f.toLowerCase().contains("var")));
    }

    @Test
    void searchMemories_returnsRelevantFactsForInjectionQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("dependency injection pattern");
        assertFalse(results.isEmpty());
        assertTrue(results.stream().anyMatch(f -> f.toLowerCase().contains("constructor")));
    }

    @Test
    void searchMemories_filtersUnrelatedPhysicsQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("quantum physics entanglement");
        QlawkusTestUtils.assertConditionOrMock(results.isEmpty(),
                "Unrelated query should return no results. Got: " + results);
    }

    @Test
    void searchMemories_filtersUnrelatedCookingQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("cooking recipe pasta carbonara");
        QlawkusTestUtils.assertConditionOrMock(results.isEmpty(),
                "Unrelated query should return no results. Got: " + results);
    }

    @Test
    void searchMemories_filtersUnrelatedFootballQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("football world cup winners");
        QlawkusTestUtils.assertConditionOrMock(results.isEmpty(),
                "Unrelated query should return no results. Got: " + results);
    }

    @Test
    void searchMemories_filtersUnrelatedPaintingQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("painting techniques watercolor");
        QlawkusTestUtils.assertConditionOrMock(results.isEmpty(),
                "Unrelated query should return no results. Got: " + results);
    }

    @Test
    void searchMemories_filtersUnrelatedYogaQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("yoga meditation breathing techniques");
        QlawkusTestUtils.assertConditionOrMock(results.isEmpty(),
                "Unrelated query should return no results. Got: " + results);
    }

    @Test
    void searchMemories_filtersUnrelatedRealEstateQuery() {
        seedFacts();
        List<String> results = searchMemoriesTool.searchMemories("real estate investment strategy");
        QlawkusTestUtils.assertConditionOrMock(results.isEmpty(),
                "Unrelated query should return no results. Got: " + results);
    }
}
