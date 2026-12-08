package dev.omatheusmesmo.qlawkus.store.pg.reconcile;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InvalidRequestException;

class CognitionReconcilerSkipMessageTest {

    @Test
    void aSkippedFactNamesItsFailureClassAndTheRetryAction() {
        String message = CognitionReconciler.skippedFactMessage("fact-1", new IllegalStateException("boom"));

        assertTrue(message.startsWith(
                "Skipping fact fact-1: it failed to mirror into pgvector (IllegalStateException)."), message);
        assertTrue(message.contains("POST /api/admin/cognition/reconcile"), message);
    }

    @Test
    void aRejectedInputIsNotReportedAsSomethingToRetry() {
        String message = CognitionReconciler.skippedFactMessage("fact-1",
                new InvalidRequestException(new HttpException(422, "input rejected")));

        assertTrue(message.contains("the embedding provider rejected the request"), message);
        assertFalse(message.contains("reachable"), message);
    }

    @Test
    void theSkippedMessageCarriesNoFactText() {
        String message = CognitionReconciler.skippedFactMessage("fact-1",
                new IllegalStateException("the owner lives in Sao Paulo"));

        assertFalse(message.contains("Sao Paulo"), message);
    }
}
