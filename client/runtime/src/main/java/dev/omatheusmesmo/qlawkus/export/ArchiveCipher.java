package dev.omatheusmesmo.qlawkus.export;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.Channels;
import java.nio.channels.WritableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.exceptionfactory.jagged.PayloadException;
import com.exceptionfactory.jagged.RecipientStanza;
import com.exceptionfactory.jagged.RecipientStanzaReader;
import com.exceptionfactory.jagged.framework.stream.StandardDecryptingChannelFactory;
import com.exceptionfactory.jagged.framework.stream.StandardEncryptingChannelFactory;
import com.exceptionfactory.jagged.scrypt.ScryptRecipientStanzaReaderFactory;
import com.exceptionfactory.jagged.scrypt.ScryptRecipientStanzaWriterFactory;

/**
 * An exported archive encrypted with a passphrase, as an <a href="https://age-encryption.org/v1">age</a> file with one
 * scrypt recipient, so that the {@code age} tool opens it too. The format and its cryptography are the ones of the jagged
 * library.
 */
public final class ArchiveCipher {

    static final String REFUSAL = "The passphrase is wrong, or the archive is damaged or was made by a newer release. "
            + "Nothing was imported.";

    private static final byte[] INTRO = "age-encryption.org/v1\n".getBytes(StandardCharsets.US_ASCII);
    private static final int WORK_FACTOR = 17;
    private static final int MAX_WORK_FACTOR = 18;

    /** Writes what is to be encrypted. It does not have to close the stream, and closing it ends nothing. */
    public interface Content {
        void writeTo(OutputStream out) throws IOException;
    }

    private ArchiveCipher() {
    }

    /**
     * The last chunk is written only when {@code content} returns, so a file of a write that failed is refused.
     * {@code out} is not closed.
     */
    public static void encrypt(OutputStream out, char[] passphrase, Content content) throws IOException {
        encrypt(out, passphrase, WORK_FACTOR, content);
    }

    static void encrypt(OutputStream out, char[] passphrase, int workFactor, Content content) throws IOException {
        byte[] secret = utf8(passphrase);
        Discardable target = new Discardable(Channels.newChannel(out));
        try (WritableByteChannel sealed = new StandardEncryptingChannelFactory().newEncryptingChannel(target,
                List.of(ScryptRecipientStanzaWriterFactory.newRecipientStanzaWriter(secret, workFactor)))) {
            boolean whole = false;
            try {
                content.writeTo(unclosable(Channels.newOutputStream(sealed)));
                whole = true;
            } finally {
                target.discard = !whole;
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
        out.flush();
    }

    public static boolean isEncrypted(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return Arrays.equals(in.readNBytes(INTRO.length), INTRO);
        }
    }

    /**
     * Writes the content of {@code file} to {@code target}, which is only there when all of it was authenticated.
     *
     * @throws ImportRefusedException when the passphrase is wrong or the file is not whole, with one message for both
     */
    public static void decrypt(Path file, char[] passphrase, Path target) throws IOException {
        byte[] secret = utf8(passphrase);
        long size = Files.size(file);
        boolean whole = false;
        try (OutputStream out = Files.newOutputStream(target);
                InputStream in = Files.newInputStream(file);
                InputStream opened = Channels.newInputStream(new StandardDecryptingChannelFactory().newDecryptingChannel(
                        Channels.newChannel(in),
                        List.of(bounded(ScryptRecipientStanzaReaderFactory.newRecipientStanzaReader(secret)))))) {
            copy(opened, out, size);
            whole = true;
        } catch (GeneralSecurityException | RuntimeException | PayloadException e) {
            throw new ImportRefusedException(REFUSAL);
        } finally {
            Arrays.fill(secret, (byte) 0);
            if (!whole) {
                Files.deleteIfExists(target);
            }
        }
    }

    /**
     * Copies at most {@code limit} bytes, because the content is always smaller than the file that holds it. It stops at the
     * first failed read. {@code InputStream.transferTo} into a file must not be used here: the JDK drops a read failure that
     * comes after some bytes and reads again, and the decrypting channel then gives data without end.
     */
    static void copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buffer = new byte[8192];
        long written = 0;
        for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
            written += read;
            if (written > limit) {
                throw new ImportRefusedException(REFUSAL);
            }
            out.write(buffer, 0, read);
        }
    }

    /** Looks at what the file asks for before any key is derived: the library alone would take up to 1 GiB of memory. */
    static RecipientStanzaReader bounded(RecipientStanzaReader scrypt) {
        return stanzas -> {
            List<RecipientStanza> recipients = new ArrayList<>();
            stanzas.forEach(recipients::add);
            if (recipients.size() != 1 || !recipients.getFirst().getType().equals("scrypt")) {
                throw new ImportRefusedException(REFUSAL);
            }
            List<String> arguments = new ArrayList<>();
            recipients.getFirst().getArguments().forEach(arguments::add);
            if (arguments.size() != 2 || Integer.parseInt(arguments.getLast()) > MAX_WORK_FACTOR) {
                throw new ImportRefusedException(REFUSAL);
            }
            return scrypt.getFileKey(recipients);
        };
    }

    private static byte[] utf8(char[] passphrase) {
        ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(passphrase));
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        if (encoded.hasArray()) {
            Arrays.fill(encoded.array(), (byte) 0);
        }
        return bytes;
    }

    private static OutputStream unclosable(OutputStream out) {
        return new FilterOutputStream(out) {
            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                out.write(bytes, offset, length);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        };
    }

    /**
     * Where the encrypting channel writes. Closing that channel always seals a last chunk, which would make a file that was
     * cut look whole, so what comes after a failure is dropped. The stream under it stays open either way.
     */
    private static final class Discardable implements WritableByteChannel {

        private final WritableByteChannel out;
        private boolean discard;
        private boolean open = true;

        private Discardable(WritableByteChannel out) {
            this.out = out;
        }

        @Override
        public int write(ByteBuffer source) throws IOException {
            if (!discard) {
                return out.write(source);
            }
            int dropped = source.remaining();
            source.position(source.limit());
            return dropped;
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
        }
    }
}
