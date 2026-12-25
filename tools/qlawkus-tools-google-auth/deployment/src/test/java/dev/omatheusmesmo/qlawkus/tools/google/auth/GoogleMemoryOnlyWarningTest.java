package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.quarkus.scheduler.Scheduler;

class GoogleMemoryOnlyWarningTest {

    private static final String PASSPHRASE = "planted-passphrase-value";
    private static final String DATASOURCE_URL = "quarkus.datasource.\"google-auth\".jdbc.url";

    @Test
    void aTokenThatCannotBeKeptWarnsWithOnlyTheMissingAliasesAndNeverTheValue() {
        CredentialVaultService vault = VaultFixture.vault(false, true, Optional.of(PASSPHRASE), false);
        GoogleKeystoreCredential keystore = mock(GoogleKeystoreCredential.class);
        doThrow(new IllegalStateException("keystore is locked")).when(keystore).save(any());
        vault.keystoreCredential = keystore;
        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.newJob(anyString())).thenReturn(mock(Scheduler.JobDefinition.class, RETURNS_SELF));
        vault.scheduler = scheduler;

        try (CapturedLogs logs = new CapturedLogs()) {
            vault.onRefreshTokenCaptured(new RefreshTokenCapturedEvent("planted-refresh-token", "scope"));

            List<String> warnings = logs.lines().stream()
                    .filter(line -> line.contains("could not be stored in the secrets keystore"))
                    .toList();
            assertFalse(warnings.isEmpty(), logs.text());
            String warning = warnings.get(0);
            assertTrue(warning.contains(DATASOURCE_URL), warning);
            assertFalse(warning.contains("encryption-passphrase"), warning);
            assertFalse(warning.contains("vault.enabled"), warning);
            assertFalse(logs.text().contains(PASSPHRASE), logs.text());
        }
    }
}
