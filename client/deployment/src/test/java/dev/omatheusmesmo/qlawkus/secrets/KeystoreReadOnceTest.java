package dev.omatheusmesmo.qlawkus.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Several configuration factories need the stored secrets at every boot, and decrypting each entry is slow on
 * purpose, so an unchanged keystore is decrypted once. A changed one is always read again.
 */
class KeystoreReadOnceTest {

    private static final char[] PASSWORD = "fixture-store-password".toCharArray();
    private static final String ALIAS = "example.token";

    @TempDir
    Path directory;

    private Path file;
    private URL location;

    @BeforeEach
    void aKeystoreWithOneSecret() throws Exception {
        file = directory.resolve("secrets.p12");
        location = file.toUri().toURL();
        KeystoreSecrets.put(file, PASSWORD, ALIAS, "first");
    }

    @Test
    void anUnchangedKeystoreIsDecryptedOnce() {
        Map<String, String> first = KeystoreSecrets.readAll(location, PASSWORD);

        assertEquals(Map.of(ALIAS, "first"), first);
        assertSame(first, KeystoreSecrets.readAll(location, PASSWORD.clone()));
    }

    @Test
    void aSecretWrittenByTheAgentIsSeenAtOnce() throws Exception {
        KeystoreSecrets.readAll(location, PASSWORD);
        FileTime before = Files.getLastModifiedTime(file);

        KeystoreSecrets.put(file, PASSWORD, ALIAS, "other");
        Files.setLastModifiedTime(file, before);

        assertEquals("other", KeystoreSecrets.readAll(location, PASSWORD).get(ALIAS));
    }

    @Test
    void aSecretDeletedByTheAgentIsGoneAtOnce() {
        KeystoreSecrets.readAll(location, PASSWORD);

        KeystoreSecrets.delete(file, PASSWORD, ALIAS);

        assertEquals(Map.of(), KeystoreSecrets.readAll(location, PASSWORD));
    }

    @Test
    void aKeystoreReplacedFromOutsideIsReadAgain() throws Exception {
        Path replacement = directory.resolve("replacement.p12");
        KeystoreSecrets.put(replacement, PASSWORD, ALIAS, "outside");
        KeystoreSecrets.readAll(location, PASSWORD);

        Files.write(file, Files.readAllBytes(replacement));
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().plusSeconds(5)));

        assertEquals("outside", KeystoreSecrets.readAll(location, PASSWORD).get(ALIAS));
    }

    @Test
    void aWrongPasswordIsRefusedEvenWhenTheSecretsAreKnown() {
        KeystoreSecrets.readAll(location, PASSWORD);

        assertThrows(IllegalStateException.class,
                () -> KeystoreSecrets.readAll(location, "not-the-password".toCharArray()));
    }
}
