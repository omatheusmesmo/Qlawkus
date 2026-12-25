package dev.omatheusmesmo.qlawkus.devui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;

/** The stores return null until a persona and a profile exist, and the pages must open anyway. */
class DevUiWithoutPersonaTest {

    private final QlawkusDevUIJsonRPCService service = new QlawkusDevUIJsonRPCService();

    @BeforeEach
    void anInstanceWithEmptyStores() {
        service.soulStore = mock(SoulStore.class);
        service.userProfileStore = mock(UserProfileStore.class);
    }

    @Test
    void thePagesShowEmptyValues() {
        assertEquals("", service.getSoul().get("name"));
        assertEquals("", service.getSoul().get("mood"));
        assertEquals("", service.getUserProfile().get("profile"));
    }

    @Test
    void savingSaysThatThereIsNothingToChange() {
        assertThrows(IllegalStateException.class, () -> service.saveSoul("Ada", null, null, null));
        assertThrows(IllegalStateException.class, () -> service.saveUserProfile("Ada", null));

        verify(service.soulStore, never()).save(any());
        verify(service.userProfileStore, never()).save(any());
    }
}
