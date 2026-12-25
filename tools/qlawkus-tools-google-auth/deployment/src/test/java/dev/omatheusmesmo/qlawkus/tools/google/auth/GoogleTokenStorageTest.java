package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class GoogleTokenStorageTest {

    private static final String PASSPHRASE = "planted-passphrase-value";
    private static final String DATASOURCE_URL = "quarkus.datasource.\"google-auth\".jdbc.url";
    private static final String DATASOURCE_USERNAME = "quarkus.datasource.\"google-auth\".username";
    private static final String DATASOURCE_PASSWORD = "quarkus.datasource.\"google-auth\".password";
    private static final String PASSPHRASE_ALIAS = "qlawkus.google.vault.encryption-passphrase";
    private static final String VAULT_ENABLED_ALIAS = "qlawkus.google.vault.enabled";

    @Test
    void aDatabaseVaultWithAPassphraseIsReadyAndNothingIsMissing() {
        GoogleTokenStorage storage = storage(true, true, Optional.of(PASSPHRASE));

        assertTrue(storage.databaseVaultReady());
        assertTrue(storage.missing().isEmpty(), storage.missing().toString());
    }

    @Test
    void withoutTheDatasourceOnlyItsThreeAliasesAreMissing() {
        GoogleTokenStorage storage = storage(false, true, Optional.of(PASSPHRASE));

        assertFalse(storage.databaseVaultReady());
        assertEquals(List.of(DATASOURCE_URL, DATASOURCE_USERNAME, DATASOURCE_PASSWORD), storage.missing());
        assertEquals("store " + DATASOURCE_URL + ", " + DATASOURCE_USERNAME + " and " + DATASOURCE_PASSWORD
                + " in the secrets keystore, restart, then authorize Google once more.", storage.howToPersist());
    }

    @Test
    void aMissingPassphraseIsNamedByItsAliasAndNothingElse() {
        GoogleTokenStorage storage = storage(true, true, Optional.empty());

        assertEquals(List.of(PASSPHRASE_ALIAS), storage.missing());
        assertEquals("store " + PASSPHRASE_ALIAS
                + " in the secrets keystore, restart, then authorize Google once more.", storage.howToPersist());
    }

    @Test
    void aBlankPassphraseCountsAsMissing() {
        GoogleTokenStorage storage = storage(true, true, Optional.of("   "));

        assertFalse(storage.databaseVaultReady());
        assertEquals(List.of(PASSPHRASE_ALIAS), storage.missing());
    }

    @Test
    void aDisabledVaultIsNamedByItsAlias() {
        GoogleTokenStorage storage = storage(true, false, Optional.of(PASSPHRASE));

        assertEquals(List.of(VAULT_ENABLED_ALIAS), storage.missing());
    }

    @Test
    void theSentenceNeverCarriesThePassphraseValueOrAnEnvironmentVariable() {
        GoogleTokenStorage storage = storage(false, true, Optional.of(PASSPHRASE));

        String sentence = storage.howToPersist();

        assertFalse(sentence.contains(PASSPHRASE), sentence);
        assertFalse(sentence.contains("QLAWKUS_"), sentence);
        assertFalse(sentence.contains("QUARKUS_"), sentence);
        assertFalse(sentence.contains("encryption-passphrase"), sentence);
    }

    private static GoogleTokenStorage storage(boolean datasource, boolean vaultEnabled,
            Optional<String> passphrase) {
        GoogleAuthDatabase database = mock(GoogleAuthDatabase.class);
        when(database.isActive()).thenReturn(datasource);
        GoogleVaultConfig vaultConfig = mock(GoogleVaultConfig.class);
        when(vaultConfig.enabled()).thenReturn(vaultEnabled);
        when(vaultConfig.encryptionPassphrase()).thenReturn(passphrase);
        return new GoogleTokenStorage(database, vaultConfig);
    }
}
