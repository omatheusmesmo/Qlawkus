package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class GoogleAuthorizedMessageTest {

    private static final String HOW_TO_PERSIST = "store qlawkus.google.vault.encryption-passphrase in the secrets "
            + "keystore, restart, then authorize Google once more.";

    @Test
    void aKeptAuthorizationKeepsTheUnchangedMessage() {
        assertEquals("Google is authorized.", GoogleAuthorizationService.authorizedMessage(false, true, ""));
    }

    @Test
    void aKeptAuthorizationKeepsTheUnchangedChatAnswer() {
        assertEquals("Google is authorized. I am picking up your earlier request.",
                GoogleAuthorizationService.authorizedMessage(true, true, ""));
    }

    @Test
    void aMemoryOnlyAuthorizationWarnsAndNamesWhatToStore() {
        assertEquals("Google is authorized. It is kept in memory only and will be lost at the next restart. "
                + "To keep it: " + HOW_TO_PERSIST,
                GoogleAuthorizationService.authorizedMessage(false, false,
                        HOW_TO_PERSIST));
    }

    @Test
    void aMemoryOnlyChatAnswerKeepsThePickUpAndTheWarning() {
        assertEquals("Google is authorized. I am picking up your earlier request. It is kept in memory only and "
                + "will be lost at the next restart. To keep it: " + HOW_TO_PERSIST,
                GoogleAuthorizationService.authorizedMessage(true, false, HOW_TO_PERSIST));
    }
}
