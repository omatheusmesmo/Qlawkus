package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;

class GoogleDiagnosticsTest {

    private static final String PASSPHRASE = "s3cr3t-pass";

    @Test
    void theVaultInTheDatabaseIsOkAndNamesNothingMissing() {
        DiagnosticLine line = line(true, true, Optional.of(PASSPHRASE), true);

        assertEquals("google", line.subsystem());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
        assertEquals("datasource=on vault=db authorized=yes", line.summary());
        assertNull(line.action());
    }

    @Test
    void aWorkingVaultWithoutACredentialAsksForAnAuthorization() {
        DiagnosticLine line = line(true, true, Optional.of(PASSPHRASE), false);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=on vault=db authorized=no", line.summary());
        assertEquals("Google is not authorized: authorize it from the console or with startGoogleAuthorization.",
                line.action());
    }

    @Test
    void aStoredCredentialThatCannotBeRenewedIsDegradedWithTheAuthorizeAction() {
        DiagnosticLine line = line(true, true, Optional.of(PASSPHRASE), true, true);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=on vault=db authorized=no renew=failed", line.summary());
        assertTrue(line.action().contains("startGoogleAuthorization"), line.action());
    }

    @Test
    void aStoredCredentialThatCannotBeDecryptedIsDegradedWithTheAuthorizeAction() {
        CredentialVaultService vault = vault(true, true, Optional.of(PASSPHRASE), true, false, false);
        doReturn(false).when(vault).hasUsableRefreshToken();

        DiagnosticLine line = line(true, vault);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=on vault=db authorized=no decrypt=failed", line.summary());
        assertTrue(line.action().contains("startGoogleAuthorization"), line.action());
    }

    @Test
    void aStoredCredentialWithInvalidGrantReportsDegradedAndNotAuthorizedYes() {
        DiagnosticLine dbLine = line(true, true, Optional.of(PASSPHRASE), true, true, true);
        assertEquals(DiagnosticLine.Severity.DEGRADED, dbLine.severity());
        assertEquals("datasource=on vault=db authorized=no renew=invalid_grant", dbLine.summary());

        DiagnosticLine keystoreLine = line(false, true, Optional.of(PASSPHRASE), true, true, true);
        assertEquals(DiagnosticLine.Severity.DEGRADED, keystoreLine.severity());
        assertTrue(keystoreLine.summary().contains("authorized=no"), keystoreLine.summary());
    }

    @Test
    void withoutADatabaseTheCredentialInTheKeystoreIsOk() {
        DiagnosticLine line = line(false, false, Optional.empty(), true);

        assertEquals(DiagnosticLine.Severity.OK, line.severity());
        assertEquals("datasource=off vault=keystore authorized=yes", line.summary());
        assertNull(line.action());
    }

    @Test
    void aDatabaseWithoutAPassphraseUsesTheKeystoreToo() {
        DiagnosticLine line = line(true, true, Optional.of("   "), false);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=on vault=keystore authorized=no", line.summary());
        assertTrue(line.action().startsWith("Google is not authorized"), line.action());
    }

    @Test
    void anUnusableKeystoreSaysTheTokensAreLostOnRestart() {
        CredentialVaultService vault = vault(false, false, Optional.empty(), true, false, false);
        doReturn(false).when(vault).keptInKeystore();

        DiagnosticLine line = line(false, vault);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=off vault=memory authorized=yes", line.summary());
        assertTrue(line.action().startsWith("Google tokens are lost on restart"), line.action());
        assertTrue(line.action().contains("quarkus.datasource.\"google-auth\".jdbc.url"), line.action());
        assertTrue(line.action().contains("qlawkus.google.vault.encryption-passphrase"), line.action());
        assertFalse(line.action().contains("QLAWKUS_"), line.action());
    }

    @Test
    void thePassphraseNeverAppearsInAnyLine() {
        for (boolean datasource : new boolean[] { true, false }) {
            for (boolean enabled : new boolean[] { true, false }) {
                for (boolean authorized : new boolean[] { true, false }) {
                    DiagnosticLine line = line(datasource, enabled, Optional.of(PASSPHRASE), authorized);

                    assertFalse(line.summary().contains(PASSPHRASE), line.summary());
                    assertFalse(String.valueOf(line.action()).contains(PASSPHRASE), line.action());
                }
            }
        }
    }

    private static DiagnosticLine line(boolean datasource, boolean vaultEnabled, Optional<String> passphrase,
            boolean authorized) {
        return line(datasource, vaultEnabled, passphrase, authorized, false);
    }

    private static DiagnosticLine line(boolean datasource, boolean vaultEnabled, Optional<String> passphrase,
            boolean authorized, boolean renewalFailing) {
        return line(datasource, vaultEnabled, passphrase, authorized, renewalFailing, false);
    }

    private static DiagnosticLine line(boolean datasource, boolean vaultEnabled, Optional<String> passphrase,
            boolean authorized, boolean renewalFailing, boolean reauthRequired) {
        CredentialVaultService vault = vault(datasource, vaultEnabled, passphrase, authorized, renewalFailing, reauthRequired);
        return line(datasource, vault);
    }

    private static DiagnosticLine line(boolean datasource, CredentialVaultService vault) {
        return new GoogleDiagnostics(database(datasource), vault).lines().getFirst();
    }

    private static GoogleAuthDatabase database(boolean active) {
        GoogleAuthDatabase database = mock(GoogleAuthDatabase.class);
        when(database.isActive()).thenReturn(active);
        return database;
    }

    private static CredentialVaultService vault(boolean datasource, boolean vaultEnabled, Optional<String> passphrase,
            boolean authorized, boolean renewalFailing, boolean reauthRequired) {
        GoogleAuthDatabase database = database(datasource);
        GoogleVaultConfig vaultConfig = mock(GoogleVaultConfig.class);
        when(vaultConfig.enabled()).thenReturn(vaultEnabled);
        when(vaultConfig.encryptionPassphrase()).thenReturn(passphrase);

        CredentialVaultService vault = new CredentialVaultService(vaultConfig, null, null, null, database, null, null,
                new GoogleTokenStorage(database, vaultConfig), null);
        CredentialVaultService vaults = spy(vault);
        doReturn(authorized).when(vaults).hasCredential();
        doReturn(authorized).when(vaults).hasUsableRefreshToken();
        doReturn(renewalFailing).when(vaults).renewalFailing();
        doReturn(reauthRequired).when(vaults).reauthorizationRequired();
        doReturn(true).when(vaults).keptInKeystore();
        return vaults;
    }
}
