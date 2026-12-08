package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.KeyStore;
import java.util.Map;
import java.util.Optional;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.ShellConfig;

class ChildEnvironmentSecretNameTest {

    private static final String PREFIX = "qlawkus.shell.secret-env.\"";

    @Test
    void aTokenSavedInTheKeystoreIsFoundUnderItsEnvironmentName() throws Exception {
        String name = nameAfterKeystoreRoundTrip(ChildEnvironment.GH_TOKEN);

        Map<String, String> secrets = configuredSecrets(Map.of(name, Optional.of("from-keystore")));

        assertEquals(Map.of(ChildEnvironment.GH_TOKEN, "from-keystore"), secrets);
    }

    @Test
    void theKeystoreValueWinsOverTheSameNameFromALowerRankedSource() {
        Map<String, String> secrets = configuredSecrets(Map.of(
                "NPM_TOKEN", Optional.of("from-properties"),
                "npm_token", Optional.of("from-keystore")));

        assertEquals(Map.of("NPM_TOKEN", "from-keystore"), secrets);
    }

    @Test
    void anAbsentKeystoreValueKeepsTheOtherOne() {
        Map<String, String> secrets = configuredSecrets(Map.of(
                "NPM_TOKEN", Optional.of("from-properties"),
                "npm_token", Optional.empty()));

        assertEquals(Map.of("NPM_TOKEN", "from-properties"), secrets);
    }

    private static Map<String, String> configuredSecrets(Map<String, Optional<String>> configured) {
        ShellConfig shellConfig = mock(ShellConfig.class);
        when(shellConfig.secretEnv()).thenReturn(configured);
        ChildEnvironment environment = new ChildEnvironment();
        environment.shellConfig = shellConfig;
        return environment.configuredSecrets();
    }

    private static String nameAfterKeystoreRoundTrip(String environmentName) throws Exception {
        char[] password = "unit-test".toCharArray();
        KeyStore written = KeyStore.getInstance("PKCS12");
        written.load(null, null);
        written.setEntry(PREFIX + environmentName + "\"",
                new KeyStore.SecretKeyEntry(new SecretKeySpec(new byte[] { 1, 2, 3 }, "AES")),
                new KeyStore.PasswordProtection(password));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        written.store(bytes, password);
        KeyStore read = KeyStore.getInstance("PKCS12");
        read.load(new ByteArrayInputStream(bytes.toByteArray()), password);
        String alias = read.aliases().nextElement();
        return alias.substring(PREFIX.length(), alias.length() - 1);
    }
}
