package dev.omatheusmesmo.qlawkus.tools.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.SecretsConfig;
import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretConfigSourceFactory;
import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;
import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

class McpVaultEntriesBootTest {

    private static final String PASSWORD = "fixture-store-password";
    private static final String TOKENS = "qlawkus.mcp.servers.docs.oauth.tokens";
    private static final String HEADER = "qlawkus.mcp.servers.docs.headers.authorization";

    @TempDir
    Path directory;

    @Test
    void theEntriesTheMcpClientKeepsInTheKeystoreAreWrittenAndDoNotStopTheBoot() {
        Path file = directory.resolve("secrets.p12");
        KeystoreSecretWriter vault = new KeystoreSecretWriter(secretsConfig(file));
        vault.setSecret(TOKENS, "{\"access_token\":\"fixture\"}");
        vault.setSecret(HEADER, "Bearer fixture");

        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withConverter(Duration.class, 100, new DurationConverter())
                .withMapping(McpConfig.class)
                .withSources(new KeystoreSecretConfigSourceFactory())
                .withSources(new PropertiesConfigSource(Map.of(
                        "qlawkus.secrets.keystore-path", file.toString(),
                        "qlawkus.secrets.keystore-password", PASSWORD), "application", 250))
                .build();

        assertEquals(Optional.of("Bearer fixture"), vault.readSecret(HEADER));
        assertEquals(16, config.getValue("qlawkus.mcp.max-servers", int.class));
    }

    private SecretsConfig secretsConfig(Path file) {
        return new SecretsConfig() {
            @Override
            public String keystorePath() {
                return file.toString();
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
