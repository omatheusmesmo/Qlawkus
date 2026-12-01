package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import java.util.Optional;
import org.junit.jupiter.api.Test;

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
    void aStoredCredentialWithInvalidGrantReportsDegradedAndNotAuthorizedYes() {
        DiagnosticLine dbLine = line(true, true, Optional.of(PASSPHRASE), true, true, true);
        assertEquals(DiagnosticLine.Severity.DEGRADED, dbLine.severity());
        assertEquals("datasource=on vault=db authorized=no renew=invalid_grant", dbLine.summary());

        DiagnosticLine memLine = line(false, true, Optional.of(PASSPHRASE), true, true, true);
        assertEquals(DiagnosticLine.Severity.DEGRADED, memLine.severity());
        assertTrue(memLine.summary().contains("authorized=no"), memLine.summary());
    }

    @Test
    void aMissingDatasourceKeepsTheTokensInMemoryAndSaysWhy() {
        DiagnosticLine line = line(false, true, Optional.of(PASSPHRASE), false);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=off vault=memory authorized=no missing=datasource", line.summary());
        assertTrue(line.action().startsWith("Google tokens are lost on restart."));
    }

    @Test
    void aMissingPassphraseIsNamedWithoutItsValue() {
        DiagnosticLine line = line(true, true, Optional.empty(), false);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("datasource=on vault=memory authorized=no missing=passphrase", line.summary());
    }

    @Test
    void aBlankPassphraseCountsAsMissing() {
        DiagnosticLine line = line(true, true, Optional.of("   "), false);

        assertEquals("datasource=on vault=memory authorized=no missing=passphrase", line.summary());
    }

    @Test
    void aDisabledVaultIsNamedAsMissing() {
        DiagnosticLine line = line(true, false, Optional.of(PASSPHRASE), true);

        assertEquals("datasource=on vault=memory authorized=yes missing=vault", line.summary());
    }

    @Test
    void thePassphraseNeverAppearsInAnyLine() {
        for (boolean datasource : new boolean[] {true, false}) {
            for (boolean enabled : new boolean[] {true, false}) {
                for (boolean authorized : new boolean[] {true, false}) {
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
        GoogleAuthDatabase database = mock(GoogleAuthDatabase.class);
        when(database.isActive()).thenReturn(datasource);
        GoogleVaultConfig vaultConfig = mock(GoogleVaultConfig.class);
        when(vaultConfig.enabled()).thenReturn(vaultEnabled);
        when(vaultConfig.encryptionPassphrase()).thenReturn(passphrase);

        CredentialVaultService vault = new CredentialVaultService();
        vault.database = database;
        vault.vaultConfig = vaultConfig;
        CredentialVaultService vaults = spy(vault);
        doReturn(authorized).when(vaults).hasCredential();
        doReturn(renewalFailing).when(vaults).renewalFailing();
        doReturn(reauthRequired).when(vaults).reauthorizationRequired();

        return new GoogleDiagnostics(database, vaultConfig, vaults).lines().get(0);
    }
}
