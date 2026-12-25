package dev.omatheusmesmo.qlawkus.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Each secret costs its own slow key derivation, so a keystore with many of them is read by several threads. */
class KeystoreParallelReadTest {

    private static final char[] PASSWORD = "test-password".toCharArray();

    @TempDir
    Path dir;

    @Test
    void everySecretOfALargeKeystoreIsReadWithItsOwnValue() throws Exception {
        Path file = dir.resolve("secrets.p12");
        Map<String, String> written = new HashMap<>();
        for (int i = 0; i < 13; i++) {
            String value = i % 3 == 0 ? "válue-" + i : "value-" + i;
            KeystoreSecrets.put(file, PASSWORD, "secret." + i, value);
            written.put("secret." + i, value);
        }

        assertEquals(written, KeystoreSecrets.readAll(file.toUri().toURL(), PASSWORD));
        assertThrows(IllegalStateException.class,
                () -> KeystoreSecrets.readAll(file.toUri().toURL(), "wrong".toCharArray()));
    }

    @ParameterizedTest
    @CsvSource({ "0, 8, 1", "1, 8, 1", "4, 8, 1", "5, 8, 2", "29, 8, 4", "29, 2, 2", "29, 1, 1" })
    void aThreadIsAddedForEveryFourSecretsUpToFourAndToTheProcessors(int secrets, int processors, int readers) {
        assertEquals(readers, KeystoreSecrets.readers(secrets, processors));
    }
}
