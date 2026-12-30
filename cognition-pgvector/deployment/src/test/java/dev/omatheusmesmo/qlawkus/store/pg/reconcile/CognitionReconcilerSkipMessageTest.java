package dev.omatheusmesmo.qlawkus.store.pg.reconcile;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CognitionReconcilerSkipMessageTest {

    @Test
    void aSkippedFactNamesItsFailureClassAndTheRetryAction() {
        String message = CognitionReconciler.skippedFactMessage("fact-1", new IllegalStateException("boom"));

        assertTrue(message.startsWith(
                "Skipping fact fact-1: it could not be copied to the database (IllegalStateException)."), message);
        assertTrue(message.contains("POST /api/admin/cognition/reconcile"), message);
    }

    @Test
    void theSkippedMessageCarriesNoFactText() {
        String message = CognitionReconciler.skippedFactMessage("fact-1",
                new IllegalStateException("the owner lives in Sao Paulo"));

        assertFalse(message.contains("Sao Paulo"), message);
    }
}
