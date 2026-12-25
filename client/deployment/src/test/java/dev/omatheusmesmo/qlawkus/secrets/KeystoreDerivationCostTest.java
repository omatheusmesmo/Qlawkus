package dev.omatheusmesmo.qlawkus.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A store holds the iteration count of each entry, and one for its integrity check, as a DER integer in clear.
 * 10000 is the default of the JDK.
 */
class KeystoreDerivationCostTest {

    private static final Pattern TEN_THOUSAND = Pattern.compile("02022710");
    private static final Pattern ONE_THOUSAND = Pattern.compile("020203e8");
    private static final int INTEGRITY_CHECK = 1;
    private static final char[] CHOSEN = "example-password".toCharArray();

    @TempDir
    Path dir;

    private Path keystore;

    @BeforeEach
    void locate() {
        keystore = dir.resolve("secrets.p12");
    }

    @Test
    void aGeneratedPasswordCostsATenthOfTheDefault() throws IOException {
        char[] generated = KeystorePasswordFile.readOrCreate(keystore, new SecureRandom());

        KeystoreSecrets.put(keystore, generated, "example.one", "first");
        KeystoreSecrets.put(keystore, generated, "example.two", "second");

        assertEquals(INTEGRITY_CHECK, entriesAt(TEN_THOUSAND));
        assertEquals(2, entriesAt(ONE_THOUSAND));
        assertEquals(Map.of("example.one", "first", "example.two", "second"), stored(generated));
    }

    @Test
    void aPasswordTheOwnerChoseKeepsTheDefaultCost() throws IOException {
        KeystoreSecrets.put(keystore, CHOSEN, "example.one", "first");
        KeystoreSecrets.put(keystore, CHOSEN, "example.two", "second");

        assertEquals(2 + INTEGRITY_CHECK, entriesAt(TEN_THOUSAND));
    }

    @Test
    void aPasswordTheOwnerWroteInTheFileKeepsTheDefaultCost() throws IOException {
        Files.writeString(KeystorePasswordFile.locate(keystore), new String(CHOSEN), StandardCharsets.UTF_8);

        KeystoreSecrets.put(keystore, CHOSEN, "example.one", "first");

        assertEquals(1 + INTEGRITY_CHECK, entriesAt(TEN_THOUSAND));
    }

    @Test
    void theNextWriteConvertsTheEntriesOfAnOlderStore() throws IOException {
        char[] generated = KeystorePasswordFile.readOrCreate(keystore, new SecureRandom());
        Path password = KeystorePasswordFile.locate(keystore);
        Path away = dir.resolve("away");
        Files.move(password, away);
        KeystoreSecrets.put(keystore, generated, "example.ascii", "first");
        KeystoreSecrets.put(keystore, generated, "example.accents", "João 🐥");
        assertEquals(2 + INTEGRITY_CHECK, entriesAt(TEN_THOUSAND));
        Files.move(away, password);

        KeystoreSecrets.put(keystore, generated, "example.new", "third");

        assertEquals(INTEGRITY_CHECK, entriesAt(TEN_THOUSAND));
        assertEquals(3, entriesAt(ONE_THOUSAND));
        assertEquals(Map.of("example.ascii", "first", "example.accents", "João 🐥", "example.new", "third"),
                stored(generated));
        assertTrue(KeystoreSecrets.delete(keystore, generated, "example.new"));
        assertEquals(2, entriesAt(ONE_THOUSAND));
    }

    private Map<String, String> stored(char[] password) throws IOException {
        return new TreeMap<>(KeystoreSecrets.readAll(keystore.toUri().toURL(), password));
    }

    private long entriesAt(Pattern iterations) throws IOException {
        return iterations.matcher(HexFormat.of().formatHex(Files.readAllBytes(keystore))).results().count();
    }
}
