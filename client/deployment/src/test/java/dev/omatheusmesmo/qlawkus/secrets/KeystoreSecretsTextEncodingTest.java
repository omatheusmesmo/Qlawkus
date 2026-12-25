package dev.omatheusmesmo.qlawkus.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class KeystoreSecretsTextEncodingTest {

    private static final char[] PASSWORD = "store-password".toCharArray();
    private static final String ALIAS = "qlawkus.test.secret";

    @TempDir
    Path dir;

    @ParameterizedTest
    @ValueSource(strings = {
            "plain value !~",
            "João Gonçalves",
            "Agent 🍊 **created with [Qlawkus](https://example.org)**",
            "first line\nsecond line"
    })
    void readsBackExactlyWhatWasWritten(String value) throws IOException {
        Path file = dir.resolve("secrets.p12");

        KeystoreSecrets.put(file, PASSWORD, ALIAS, value);

        assertEquals(value, KeystoreSecrets.read(file, PASSWORD, ALIAS));
        assertEquals(value, KeystoreSecrets.readAll(file.toUri().toURL(), PASSWORD).get(ALIAS));
    }

    @Test
    void readsAnEntryStoredTheWayKeytoolImportsAPassword() throws IOException, GeneralSecurityException {
        Path file = dir.resolve("secrets.p12");
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, PASSWORD);
        keyStore.setEntry(ALIAS,
                new KeyStore.SecretKeyEntry(
                        SecretKeyFactory.getInstance("PBE").generateSecret(new PBEKeySpec("imported".toCharArray()))),
                new KeyStore.PasswordProtection(PASSWORD));
        try (OutputStream out = Files.newOutputStream(file)) {
            keyStore.store(out, PASSWORD);
        }

        assertEquals("imported", KeystoreSecrets.read(file, PASSWORD, ALIAS));
    }
}
