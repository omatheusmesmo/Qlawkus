package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.WebApplicationException;

import org.junit.jupiter.api.Test;

/**
 * Asking the owner to authorize only helps when a token can be kept. A build without the credential vault
 * has nowhere to keep one, so it must say what to change instead of sending the owner round in circles.
 */
class GoogleNotConnectedMessageTest {

    private static final String PASSPHRASE = "planted-passphrase-value";

    @Test
    void aBuildWithoutTheVaultSaysSoInsteadOfAskingForAnAuthorization() {
        AtomicBoolean called = new AtomicBoolean();

        String text = GoogleApiDiagnostics.diagnose("list events", refusal(executorWithVault(null), called));

        assertFalse(called.get());
        assertEquals(GoogleNotConnectedException.vaultMissing().getOwnerMessage(), text);
        assertFalse(text.contains("startGoogleAuthorization"), text);
    }

    @Test
    void aVaultWithoutACredentialAsksForAnAuthorization() {
        CredentialVaultService vault = mock(CredentialVaultService.class);
        when(vault.hasCredential()).thenReturn(false);
        when(vault.persistent()).thenReturn(true);
        AtomicBoolean called = new AtomicBoolean();

        String text = GoogleApiDiagnostics.diagnose("list events", refusal(executorWithVault(vault), called));

        assertFalse(called.get());
        assertEquals(GoogleNotConnectedException.MESSAGE, text);
    }

    @Test
    void aCredentialThatWouldBeLostAtTheNextRestartSaysSoAndNamesWhatToStore() {
        CredentialVaultService vault = VaultFixture.vault(false, true, Optional.of(PASSPHRASE), false);
        AtomicBoolean called = new AtomicBoolean();

        String text = GoogleApiDiagnostics.diagnose("list events", refusal(executorWithVault(vault), called));

        assertFalse(called.get());
        assertTrue(text.contains("lost at the next restart"), text);
        assertTrue(text.contains("store quarkus.datasource.\"google-auth\".jdbc.url"), text);
        assertFalse(text.contains(PASSPHRASE), text);
    }

    @Test
    void aDatabaseVaultWithoutACredentialKeepsTheUnchangedMessage() {
        CredentialVaultService vault = VaultFixture.vault(true, true, Optional.of(PASSPHRASE), false);
        AtomicBoolean called = new AtomicBoolean();

        String text = GoogleApiDiagnostics.diagnose("list events", refusal(executorWithVault(vault), called));

        assertEquals(GoogleNotConnectedException.MESSAGE, text);
    }

    @Test
    void doesNotForceRenewOn401WhenReauthorizationIsAlreadyRequired() {
        CredentialVaultService vault = mock(CredentialVaultService.class);
        when(vault.hasCredential()).thenReturn(true);
        when(vault.reauthorizationRequired()).thenReturn(true);
        GoogleApiExecutor executor = executorWithVault(vault);

        assertThrows(WebApplicationException.class, () -> executor.executeWithAuthRetry(() -> {
            throw new WebApplicationException(401);
        }));

        verify(vault, never()).forceRenewAccessToken();
    }

    private static GoogleNotConnectedException refusal(GoogleApiExecutor executor, AtomicBoolean called) {
        return assertThrows(GoogleNotConnectedException.class, () -> executor.executeWithAuthRetry(() -> {
            called.set(true);
            return "reached Google";
        }));
    }

    @SuppressWarnings("unchecked")
    private static GoogleApiExecutor executorWithVault(CredentialVaultService vault) {
        Instance<CredentialVaultService> instance = mock(Instance.class);
        when(instance.isUnsatisfied()).thenReturn(vault == null);
        when(instance.get()).thenReturn(vault);
        GoogleApiExecutor executor = new GoogleApiExecutor();
        executor.vaultInstance = instance;
        return executor;
    }
}
