package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.FactChunker.Chunk;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.pg.EmbeddingRepository;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class TranscriptScanPgTest extends TranscriptScanContract {

    @Inject
    FactStore factStore;

    @Inject
    EmbeddingRepository rows;

    @Override
    FactStore store() {
        return factStore;
    }

    @Override
    @AfterEach
    void clear() {
        factStore.purgeAll();
    }

    @Test
    void messagesAreReadAcrossBatchesWithoutLosingOrRepeatingOne() {
        rows.insertWithoutVectors(IntStream.range(0, 2_000).mapToObj(i -> new Chunk("USER: message " + i,
                Map.of("source", "transcript", FactStore.STORED_AT, "2026-03-01T10:00:" + (10 + i / 100) + "Z"))).toList());

        List<String> found = texts(scan(null, null, false));

        assertEquals(2_000, found.size());
        assertEquals(2_000, new HashSet<>(found).size());
        assertEquals(found.reversed(), texts(scan(null, null, true)));
    }
}
