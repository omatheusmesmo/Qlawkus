package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.cognition.EpisodicConsolidatorJob;
import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FactUpdate;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFactFiles;
import dev.omatheusmesmo.qlawkus.store.pg.reconcile.CognitionReconciler;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.json.JsonMapper;

@QuarkusTest
@ConnectWireMock
@TestProfile(HybridNearDuplicatePurgeTest.HybridBackend.class)
class SingleFactHybridTest extends SingleFactContract {

    @Inject
    FactStore factStore;

    @Inject
    EpisodicStore journals;

    @Inject
    EpisodicConsolidatorJob consolidator;

    @Inject
    MemoryAdminService admin;

    @Inject
    CognitionReconciler reconciler;

    @Inject
    AgentConfig config;

    @Override
    FactStore store() {
        return factStore;
    }

    @Override
    @AfterEach
    void clear() {
        factStore.purgeAll();
        journals.purgeAll();
    }

    @Override
    void startAgain() {
        reconciler.reconcileAll();
    }

    @Test
    void aFileTheOwnerEditedStaysWhenItsEarlierTextIsDeleted() {
        factStore.store("Lives in Lisbon", Map.of("source", "remember-tool"));
        String earlier = FactChunker.factId("Lives in Lisbon");
        files().write(earlier, "Lives in Porto", Map.of("source", "remember-tool"));

        assertTrue(factStore.delete(earlier));
        reconciler.reconcileAll();

        assertEquals(List.of("Lives in Porto"), texts(factStore.list(FactQuery.first())));
    }

    @Test
    void aFileWithoutItsRowIsDeletedToo() {
        files().write("named-by-the-owner", "Has a boat", Map.of("source", "remember-tool"));

        assertTrue(factStore.delete(FactChunker.factId("Has a boat")));
        reconciler.reconcileAll();

        assertEquals(0, factStore.list(FactQuery.first()).total());
    }

    @Test
    void aDeletedJournalIsNotLearnedAgainFromItsEntry() {
        LocalDate day = LocalDate.of(2026, 3, 2);
        journals.storeEpisode(day, "The owner planned a trip", 4);
        consolidator.consolidateDate(day);
        String id = factStore.list(FactQuery.first()).facts().getFirst().id();

        assertTrue(admin.deleteFact(id));
        reconciler.reconcileAll();
        consolidator.consolidateDate(day);

        assertEquals(0, factStore.list(FactQuery.first()).total());
        assertEquals(List.of(), journals.listJournals());
    }

    @Test
    void aCorrectionReplacesTheFileAndNothingBringsTheEarlierTextBack() {
        factStore.store("Lives in Lisbon", Map.of("source", "remember-tool"));

        assertInstanceOf(FactUpdate.Updated.class,
                factStore.update(FactChunker.factId("Lives in Lisbon"), "Lives in Porto"));

        assertEquals(List.of("Lives in Porto"), files().loadAll().stream().map(fact -> fact.content()).toList());
        reconciler.reconcileAll();
        assertEquals(List.of("Lives in Porto"), texts(factStore.list(FactQuery.first())));
    }

    @Test
    void aFileEditedBackToItsFirstTextIsNotLostWithTheCorrection() {
        String first = FactChunker.factHash("Lives in Lisbon");
        factStore.store("Lives in Porto", Map.of("source", "remember-tool"));
        files().delete(FactChunker.factHash("Lives in Porto"));
        files().write(first, "Lives in Porto", Map.of("source", "remember-tool"));

        factStore.update(FactChunker.factId("Lives in Porto"), "Lives in Lisbon");

        assertEquals(List.of("Lives in Lisbon"), files().loadAll().stream().map(fact -> fact.content()).toList());
    }

    private MarkdownFactFiles files() {
        return new MarkdownFactFiles(Path.of(config.facts().root()), JsonMapper.builder().build());
    }
}
