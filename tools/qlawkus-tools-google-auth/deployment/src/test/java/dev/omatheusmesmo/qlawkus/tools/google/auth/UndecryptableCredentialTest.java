package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(VaultPassphraseMismatchProfile.class)
class UndecryptableCredentialTest {

    @Inject
    CredentialVaultService vault;

    @Inject
    @QlawTool
    GoogleAuthTool authTool;

    @BeforeEach
    @Transactional
    void seedCredentialEncryptedUnderAnotherPassphrase() {
        GoogleCredential.deleteAll();
        AesEncryptor previous = new AesEncryptor("passphrase-a");

        GoogleCredential credential = new GoogleCredential();
        credential.provider = "google";
        credential.encryptedRefreshToken = previous.encrypt("refresh-token-value");
        credential.encryptedAccessToken = previous.encrypt("access-token-value");
        credential.tokenType = "Bearer";
        credential.persist();
    }

    @Test
    void startupWithUndecryptableCredentialDoesNotThrow() {
        assertDoesNotThrow(() -> vault.resumeStoredCredential());
    }

    @Test
    void undecryptableCredentialIsReportedAsNotAuthorized() {
        vault.resumeStoredCredential();

        assertNull(vault.getAccessToken());
        assertNull(vault.getDecryptedRefreshToken());
        assertTrue(authTool.checkGoogleAuthorization().contains("not_authorized"));
    }

    @Test
    void renewalDoesNotThrowForUndecryptableCredential() {
        assertDoesNotThrow(() -> {
            vault.renewAccessToken();
            vault.renewAccessToken();
        });
    }

    @Test
    void undecryptableCredentialIsKeptForALaterCorrectPassphrase() {
        vault.resumeStoredCredential();

        assertNotNull(GoogleCredential.findByProvider("google"));
    }
}
