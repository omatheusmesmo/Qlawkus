package dev.omatheusmesmo.qlawkus.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.SecretsConfig;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

class KeystoreUnknownAliasTest {

    private static final String PASSWORD = "fixture-store-password";
    private static final String MISSPELT = "qlawkus.shell.git-emial";
    private static final String KNOWN = "qlawkus.shell.git-email";

    @TempDir
    Path directory;

    @Test
    void anEntryThatMapsToNoPropertyDoesNotReachTheConfigSource() {
        Path file = directory.resolve("secrets.p12");
        KeystoreSecrets.put(file, PASSWORD.toCharArray(), MISSPELT, "someone@example.org");
        KeystoreSecrets.put(file, PASSWORD.toCharArray(), KNOWN, "owner@example.org");

        Map<String, String> read = KeystoreSecretConfigSourceFactory.readFor(file.toString(), PASSWORD);

        assertEquals(Map.of(KNOWN, "owner@example.org"), read);
    }

    @Test
    void theConfigStillBuildsWithAMisspeltEntryInTheKeystore() {
        Path file = directory.resolve("secrets.p12");
        KeystoreSecrets.put(file, PASSWORD.toCharArray(), MISSPELT, "someone@example.org");
        KeystoreSecrets.put(file, PASSWORD.toCharArray(), KNOWN, "owner@example.org");

        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withConverter(Duration.class, 100, new DurationConverter())
                .withMapping(ShellConfig.class)
                .withSources(new KeystoreSecretConfigSourceFactory())
                .withSources(new PropertiesConfigSource(Map.of(
                        "qlawkus.secrets.keystore-path", file.toString(),
                        "qlawkus.secrets.keystore-password", PASSWORD), "application", 250))
                .build();

        assertEquals("owner@example.org", config.getConfigValue(KNOWN).getValue());
        assertNull(config.getConfigValue(MISSPELT).getValue());
    }

    @Test
    void theWriteIsRefusedWithAMessageThatNamesTheAliasAndNeverTheValue() {
        KeystoreSecretWriter writer = new KeystoreSecretWriter(config());

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> writer.setSecret(MISSPELT, "fixture-value-never-shown"));

        assertTrue(refused.getMessage().contains(MISSPELT));
        assertFalse(refused.getMessage().contains("fixture-value-never-shown"));
        assertTrue(writer.aliases().isEmpty());
    }

    @Test
    void aKnownAliasIsStillWritten() {
        KeystoreSecretWriter writer = new KeystoreSecretWriter(config());

        writer.setSecret(KNOWN, "owner@example.org");

        assertEquals(Optional.of("owner@example.org"), writer.readSecret(KNOWN));
    }

    private SecretsConfig config() {
        return new SecretsConfig() {
            @Override
            public String keystorePath() {
                return directory.resolve("secrets.p12").toString();
            }

            @Override
            public Optional<String> keystorePassword() {
                return Optional.of(PASSWORD);
            }

            @Override
            public int keystoreOrdinal() {
                return 350;
            }
        };
    }
}
