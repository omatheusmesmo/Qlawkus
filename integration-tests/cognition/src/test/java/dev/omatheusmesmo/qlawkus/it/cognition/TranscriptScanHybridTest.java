package dev.omatheusmesmo.qlawkus.it.cognition;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;

import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@ConnectWireMock
@TestProfile(HybridNearDuplicatePurgeTest.HybridBackend.class)
class TranscriptScanHybridTest extends TranscriptScanContract {

    @Inject
    FactStore factStore;

    @Override
    FactStore store() {
        return factStore;
    }

    @Override
    @AfterEach
    void clear() {
        factStore.purgeAll();
    }
}
