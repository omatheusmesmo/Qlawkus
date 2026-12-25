package dev.omatheusmesmo.qlawkus.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KeystoreDatasourceKeyTest {

    private static final String PASSWORD = "fixture-store-password";

    @TempDir
    Path directory;

    private Map<String, String> readAfterStoring(Map<String, String> aliases) {
        Path file = directory.resolve("secrets.p12");
        aliases.forEach((alias, value) -> KeystoreSecrets.put(file, PASSWORD.toCharArray(), alias, value));
        return KeystoreSecretConfigSourceFactory.readFor(file.toString(), PASSWORD);
    }

    @Test
    void aPlainDatasourceNameStoredQuotedIsPublishedUnquotedSoItNeverClashesWithTheExtension() {
        Map<String, String> read = readAfterStoring(Map.of(
                "quarkus.datasource.\"brag\".jdbc.url", "jdbc:postgresql://db.example.org/brag",
                "quarkus.datasource.\"brag\".password", "fixture-password",
                "quarkus.flyway.\"brag\".locations", "db/migration-brag"));

        assertEquals(Map.of(
                "quarkus.datasource.brag.jdbc.url", "jdbc:postgresql://db.example.org/brag",
                "quarkus.datasource.brag.password", "fixture-password",
                "quarkus.flyway.brag.locations", "db/migration-brag"), read);
    }

    @Test
    void aNameThatNeedsQuotesKeepsThem() {
        Map<String, String> read = readAfterStoring(Map.of(
                "quarkus.datasource.\"google-auth\".password", "fixture-password"));

        assertEquals(Map.of("quarkus.datasource.\"google-auth\".password", "fixture-password"), read);
    }

    @Test
    void anEntryAlreadyStoredUnquotedWinsOverItsQuotedTwin() {
        Map<String, String> read = readAfterStoring(Map.of(
                "quarkus.datasource.brag.password", "fixture-new",
                "quarkus.datasource.\"brag\".password", "fixture-old"));

        assertEquals(Map.of("quarkus.datasource.brag.password", "fixture-new"), read);
    }

    @Test
    void bothSpellingsOfADatasourcePasswordAreSecrets() {
        assertTrue(SecretPropertyCatalog.isSecret("quarkus.datasource.brag.password"));
        assertTrue(SecretPropertyCatalog.isSecret("quarkus.datasource.\"brag\".password"));
        assertFalse(SecretPropertyCatalog.isSecret("quarkus.datasource.brag.username"));
    }
}
