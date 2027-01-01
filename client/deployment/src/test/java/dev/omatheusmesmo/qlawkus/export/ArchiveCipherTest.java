package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.exceptionfactory.jagged.RecipientStanza;
import com.exceptionfactory.jagged.RecipientStanzaReader;
import com.exceptionfactory.jagged.framework.stream.StandardDecryptingChannelFactory;
import com.exceptionfactory.jagged.scrypt.ScryptRecipientStanzaReaderFactory;

import dev.omatheusmesmo.qlawkus.export.ImportSource.Limits;

class ArchiveCipherTest {

    private static final int CHUNK = 64 * 1024;
    private static final int SEALED = CHUNK + 16;
    private static final int NONCE = 16;
    private static final int CHEAP = 10;
    private static final String PASSPHRASE = "example passphrase";

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, CHUNK - 1, CHUNK, CHUNK + 1, 3 * CHUNK + 5 })
    void whatWasEncryptedComesBackWhole(int size) throws IOException {
        byte[] content = random(size);
        Path file = encrypted(content);
        Path target = directory.resolve("plain");

        ArchiveCipher.decrypt(file, PASSPHRASE.toCharArray(), target);

        assertTrue(ArchiveCipher.isEncrypted(file));
        assertArrayEquals(content, Files.readAllBytes(target));
    }

    @Test
    void nothingOfTheContentCanBeReadAndNoTwoFilesAreAlike() throws IOException {
        Path zip = Archives.of(directory, "facts/facts.jsonl", "{\"text\":\"Example fact\"}");
        Path first = encrypted(Files.readAllBytes(zip));
        Path second = encrypted(Files.readAllBytes(zip));

        String bytes = text(Files.readAllBytes(first));
        assertFalse(bytes.contains("manifest.json"));
        assertFalse(bytes.contains("facts"));
        assertFalse(bytes.split("\n")[1].equals(text(Files.readAllBytes(second)).split("\n")[1]), "a salt of its own");
    }

    @Test
    void theFileIsAnAgeFileThatTheLibraryOpensWithoutThisClass() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ArchiveCipher.encrypt(out, PASSPHRASE.toCharArray(),
                content -> content.write("Example content".getBytes(StandardCharsets.UTF_8)));
        Path file = Files.write(directory.resolve("archive.age"), out.toByteArray());

        String[] header = text(out.toByteArray()).split("\n");
        assertEquals("age-encryption.org/v1", header[0]);
        assertTrue(header[1].matches("-> scrypt [A-Za-z0-9+/]{22} 17"), header[1]);
        try (var in = Channels.newInputStream(new StandardDecryptingChannelFactory().newDecryptingChannel(
                Files.newByteChannel(file), List.of(ScryptRecipientStanzaReaderFactory
                        .newRecipientStanzaReader(PASSPHRASE.getBytes(StandardCharsets.UTF_8)))))) {
            assertEquals("Example content", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void aWrongPassphraseIsRefusedAndLeavesNothing() throws IOException {
        assertRefused(Files.readAllBytes(encrypted(random(100))), "another passphrase");
    }

    @Test
    void aChangedByteInTheHeaderIsRefused() throws IOException {
        byte[] file = Files.readAllBytes(encrypted(random(100)));
        int header = headerLength(file);
        String lines = text(file);
        for (int offset : new int[] { 0, lines.indexOf("/v1") + 2, lines.indexOf("-> ") + 3, lines.indexOf("scrypt ") + 7,
                lines.indexOf("\n--- ") - 1, header - 2, header, header + NONCE - 1 }) {
            byte[] changed = file.clone();
            changed[offset] ^= 1;
            assertRefused(changed, PASSPHRASE);
        }
    }

    @Test
    void aChangedByteInTheBodyIsRefused() throws IOException {
        byte[] file = Files.readAllBytes(encrypted(random(2 * CHUNK + 10)));
        int payload = headerLength(file) + NONCE;
        for (int offset : new int[] { payload, payload + SEALED + 7, file.length - 1 }) {
            byte[] changed = file.clone();
            changed[offset] ^= 1;
            assertRefused(changed, PASSPHRASE);
        }
    }

    @Test
    void aFileThatWasCutExtendedOrReorderedIsRefused() throws IOException {
        byte[] file = Files.readAllBytes(encrypted(random(2 * CHUNK + 10)));
        int header = headerLength(file);
        int payload = header + NONCE;
        for (int length : new int[] { 0, 4, header - 1, header, payload, payload + 5, payload + SEALED, payload + 2 * SEALED,
                file.length - 1 }) {
            assertRefused(Arrays.copyOf(file, length), PASSPHRASE);
        }
        assertRefused(Arrays.copyOf(file, file.length + 1), PASSPHRASE);

        byte[] swapped = file.clone();
        System.arraycopy(file, payload + SEALED, swapped, payload, SEALED);
        System.arraycopy(file, payload, swapped, payload + SEALED, SEALED);
        assertRefused(swapped, PASSPHRASE);
    }

    @Test
    void damageAfterTheFirstChunkEndsInARefusalAndNotInEndlessOutput() throws IOException {
        byte[] file = Files.readAllBytes(encrypted(random(2 * CHUNK + 10)));
        byte[] changed = file.clone();
        changed[headerLength(file) + NONCE + SEALED + 7] ^= 1;

        assertRefused(changed, PASSPHRASE);
    }

    @Test
    void neverMoreIsWrittenThanTheEncryptedFileHolds() {
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                return 0;
            }
        };
        ByteArrayOutputStream out = new ByteArrayOutputStream() {
            @Override
            public void write(byte[] bytes, int offset, int length) {
                if (size() + length > 100_000) {
                    throw new AssertionError("written past the limit");
                }
                super.write(bytes, offset, length);
            }
        };

        ImportRefusedException refused = assertTimeoutPreemptively(Duration.ofSeconds(3),
                () -> assertThrows(ImportRefusedException.class, () -> ArchiveCipher.copy(endless, out, 100_000)));

        assertEquals(ArchiveCipher.REFUSAL, refused.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 100, CHUNK, 2 * CHUNK + 10 })
    void aWriteThatFailsGivesAFileThatIsRefused(int written) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        assertThrows(IOException.class, () -> ArchiveCipher.encrypt(out, PASSPHRASE.toCharArray(), CHEAP, content -> {
            content.write(random(written));
            content.close();
            throw new IOException("a part failed");
        }));

        assertRefused(out.toByteArray(), PASSPHRASE);
    }

    @ParameterizedTest
    @ValueSource(strings = { "19", "20", "99", "not a number" })
    void aHostileFileCannotChooseHowMuchWorkToAskFor(String factor) throws IOException {
        byte[] file = Files.readAllBytes(encrypted(random(10)));
        String changed = text(file).replaceFirst("(-> scrypt \\S+) 10\n", "$1 " + factor + "\n");

        assertFalse(reachesTheKeyDerivation(stanza("scrypt", "c2FsdA", factor)));
        assertRefused(changed.getBytes(StandardCharsets.ISO_8859_1), PASSPHRASE);
    }

    @Test
    void onlyOneScryptRecipientIsTaken() throws IOException {
        assertTrue(reachesTheKeyDerivation(stanza("scrypt", "c2FsdA", "18")));
        assertFalse(reachesTheKeyDerivation(stanza("X25519", "c2FsdA")));
        assertFalse(reachesTheKeyDerivation(stanza("scrypt", "c2FsdA", "10"), stanza("scrypt", "c2FsdA", "10")));
        assertFalse(reachesTheKeyDerivation(stanza("scrypt", "c2FsdA", "10"), stanza("X25519", "c2FsdA")));
        assertFalse(reachesTheKeyDerivation());

        String file = text(Files.readAllBytes(encrypted(random(10))));
        assertRefused(file.replaceFirst("\n--- ", "\n-> X25519 c2FsdA\n\n--- ").getBytes(StandardCharsets.ISO_8859_1),
                PASSPHRASE);
    }

    @Test
    void anEncryptedArchiveThatComesWithoutItsPassphraseIsSaidToBeOne() throws IOException {
        Path file = encrypted(Files.readAllBytes(Archives.of(directory)));

        String refusal = assertThrows(ImportRefusedException.class, () -> ImportSource.open(file, Limits.DEFAULT))
                .getMessage();

        assertTrue(refusal.contains("encrypted"), refusal);
    }

    private static boolean reachesTheKeyDerivation(RecipientStanza... stanzas) {
        AtomicBoolean reached = new AtomicBoolean();
        RecipientStanzaReader reader = ArchiveCipher.bounded(given -> {
            reached.set(true);
            return null;
        });
        try {
            reader.getFileKey(List.of(stanzas));
        } catch (Exception refused) {
            assertFalse(reached.get());
        }
        return reached.get();
    }

    private static RecipientStanza stanza(String type, String... arguments) {
        return new RecipientStanza() {
            @Override
            public String getType() {
                return type;
            }

            @Override
            public List<String> getArguments() {
                return List.of(arguments);
            }

            @Override
            public byte[] getBody() {
                return new byte[32];
            }
        };
    }

    private void assertRefused(byte[] content, String passphrase) throws IOException {
        Path file = Files.write(Files.createTempFile(directory, "changed", ".age"), content);
        Path target = Files.createTempFile(directory, "plain", ".zip");

        ImportRefusedException refused = assertTimeoutPreemptively(Duration.ofSeconds(3), () -> assertThrows(
                ImportRefusedException.class, () -> ArchiveCipher.decrypt(file, passphrase.toCharArray(), target)));

        assertEquals(ArchiveCipher.REFUSAL, refused.getMessage());
        assertFalse(Files.exists(target), "nothing that was decrypted stays");
    }

    private Path encrypted(byte[] content) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ArchiveCipher.encrypt(out, PASSPHRASE.toCharArray(), CHEAP, target -> {
            int half = content.length / 2;
            target.write(content, 0, half);
            target.flush();
            target.write(content, half, content.length - half);
        });
        return Files.write(Files.createTempFile(directory, "archive", ".age"), out.toByteArray());
    }

    private static int headerLength(byte[] file) {
        String text = text(file);
        return text.indexOf('\n', text.indexOf("\n--- ") + 1) + 1;
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] random(int size) {
        byte[] content = new byte[size];
        new Random(size).nextBytes(content);
        return content;
    }
}
