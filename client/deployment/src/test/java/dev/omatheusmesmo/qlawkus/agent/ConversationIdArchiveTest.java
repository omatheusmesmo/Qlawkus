package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class ConversationIdArchiveTest {

    @Test
    void anArchivedIdCarriesWhenItWasArchived() {
        Instant at = Instant.ofEpochMilli(1_764_633_600_000L);

        String archived = ConversationId.archived(ConversationId.SHARED, at);

        assertTrue(ConversationId.isArchived(archived));
        assertEquals(Optional.of(at), ConversationId.archivedAt(archived));
        assertTrue(archived.endsWith(ConversationId.SHARED));
    }

    @Test
    void aLiveConversationIsNotArchived() {
        assertFalse(ConversationId.isArchived(ConversationId.SHARED));
        assertEquals(Optional.empty(), ConversationId.archivedAt("telegram:42"));
        assertEquals(Optional.empty(), ConversationId.archivedAt(ConversationId.ARCHIVED_PREFIX + "x-shared"));
    }
}
