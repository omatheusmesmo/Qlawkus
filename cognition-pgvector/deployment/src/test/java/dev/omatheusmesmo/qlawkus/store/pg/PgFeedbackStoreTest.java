package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgFeedbackStoreTest extends FeedbackStoreContract {

    @Inject
    FeedbackStore store;

    @Inject
    ReplyFeedbackRepository repository;

    @Inject
    PgWriteProbe probe;

    @BeforeEach
    @AfterEach
    void emptyTable() {
        repository.deleteAll();
    }

    @Override
    FeedbackStore store() {
        return store;
    }

    @Override
    FeedbackStore afterARestart() {
        return new PgFeedbackStore(repository, probe);
    }

    @Test
    void theConfiguredBackendIsPostgreSQLAndCanBeWritten() {
        assertInstanceOf(PgFeedbackStore.class, ClientProxy.unwrap(store));
        assertDoesNotThrow(store::verifyWritable);
    }
}
