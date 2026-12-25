package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class GoogleAuthToolPersistenceTest {

    private static final String PASSPHRASE = "planted-passphrase-value";
    private static final String REFRESH_TOKEN = "planted-refresh-token";

    @Test
    void aRefreshTokenKeptOnlyInMemoryIsNotReportedAsPersisted() {
        CredentialVaultService vault = VaultFixture.vault(false, true, Optional.of(PASSPHRASE), false);
        doReturn(REFRESH_TOKEN).when(vault).getDecryptedRefreshToken();
        GoogleAuthTool tool = toolWith(vault);

        String status = tool.checkGoogleAuthorization();

        assertFalse(status.contains("Refresh token persisted: true"), status);
        assertTrue(status.contains("kept in memory only and lost at the next restart"), status);
        assertTrue(status.contains("store quarkus.datasource.\"google-auth\".jdbc.url"), status);
    }

    @Test
    void aRefreshTokenInTheDatabaseVaultIsReportedAsPersisted() {
        CredentialVaultService vault = VaultFixture.vault(true, true, Optional.of(PASSPHRASE), false);
        doReturn(REFRESH_TOKEN).when(vault).getDecryptedRefreshToken();
        GoogleAuthTool tool = toolWith(vault);

        String status = tool.checkGoogleAuthorization();

        assertTrue(status.contains("Refresh token persisted: true."), status);
    }

    private static GoogleAuthTool toolWith(CredentialVaultService vault) {
        GoogleAuthTool tool = new GoogleAuthTool();
        tool.vault = vault;
        tool.onRefreshTokenCaptured(new RefreshTokenCapturedEvent(REFRESH_TOKEN, "scope"));
        return tool;
    }
}
