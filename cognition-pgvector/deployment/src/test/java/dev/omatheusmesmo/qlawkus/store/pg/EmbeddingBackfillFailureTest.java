package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EmbeddingBackfillFailureTest {

    @Test
    void aStoppedBackfillNamesTheFailureClassAndTheAction() {
        String message = EmbeddingBackfill.stoppedMessage(
                new IllegalStateException("Could not store re-embedded vectors"));

        assertTrue(message.startsWith("Re-embedding stored vectors stopped: IllegalStateException."), message);
        assertTrue(message.contains("tried again every few minutes"), message);
        assertTrue(message.contains("embedding model and the database"), message);
    }

    @Test
    void theStoppedMessageCarriesNoExceptionText() {
        String message = EmbeddingBackfill.stoppedMessage(
                new IllegalStateException("postgres://user:secret@db/qlawkus"));

        assertFalse(message.contains("secret"), message);
        assertFalse(message.contains("postgres://"), message);
    }
}
