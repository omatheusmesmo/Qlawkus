package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * The database vault remembers which scopes the stored grant was authorized for, so a later change of
 * scopes can ask for consent again. A credential stored before that was recorded has no scopes and must
 * keep working.
 */
@QuarkusTest
@TestProfile(VaultPassphraseMismatchProfile.class)
class VaultGrantedScopesTest {

    @Inject
    CredentialVaultService vault;

    @BeforeEach
    @Transactional
    void startEmpty() {
        GoogleCredential.deleteAll();
    }

    @Transactional
    void storeLegacyCredentialWithoutScopes(String passphrase) {
        GoogleCredential credential = new GoogleCredential();
        credential.provider = "google";
        credential.encryptedRefreshToken = new AesEncryptor(passphrase).encrypt("legacy-refresh");
        credential.persist();
    }

    @Test
    void aCredentialStoredBeforeScopesWereRecordedIsUsableAndHasNoScopes() {
        storeLegacyCredentialWithoutScopes("passphrase-b");

        assertTrue(vault.hasUsableRefreshToken());
        assertEquals(Optional.empty(), vault.grantedScopes());
        assertEquals("legacy-refresh", vault.getDecryptedRefreshToken());
    }

    @Test
    void theScopesOfTheLatestAuthorizationAreStoredAndReplacedOnReauthorization() {
        vault.persistRefreshToken("first-refresh", "openid email");
        assertEquals(Optional.of("openid email"), vault.grantedScopes());

        vault.persistRefreshToken("second-refresh", "openid email calendar");

        assertEquals(Optional.of("openid email calendar"), vault.grantedScopes());
        assertEquals("second-refresh", vault.getDecryptedRefreshToken());
    }

    @Test
    void withNothingStoredThereIsNoUsableRefreshTokenAndNoScopes() {
        assertFalse(vault.hasUsableRefreshToken());
        assertEquals(Optional.empty(), vault.grantedScopes());
    }

    @Test
    void aCredentialTheCurrentPassphraseCannotDecryptIsNotUsable() {
        storeLegacyCredentialWithoutScopes("another-passphrase");

        assertFalse(vault.hasUsableRefreshToken());
    }
}
