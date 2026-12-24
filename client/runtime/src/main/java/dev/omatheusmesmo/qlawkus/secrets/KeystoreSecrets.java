package dev.omatheusmesmo.qlawkus.secrets;

import io.quarkus.logging.Log;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.FutureTask;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.PBEParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Single source of truth for the {@code qlawkus.secrets} PKCS12 convention, shared by the read side
 * ({@link KeystoreSecretConfigSourceFactory}) and the write side ({@link KeystoreSecretWriter}).
 *
 * <p>An ASCII secret is stored exactly the way {@code keytool -importpass} stores it: a PBE
 * {@link SecretKey} placed in a {@link KeyStore.SecretKeyEntry}. Any other value is stored as its
 * UTF-8 bytes, because a PBE key keeps only seven bits of each one. Reading either back with
 * {@code getKey(alias, password).getEncoded()} as UTF-8 returns the original value. Centralising both
 * sides here keeps the encoding from drifting between reader and writer.
 */
final class KeystoreSecrets {

    private static final String TYPE = "PKCS12";
    private static final String ENTRY_ALGORITHM = "PBEWithHmacSHA256AndAES_256";
    private static final int GENERATED_PASSWORD_ITERATIONS = 1000;
    private static final int SALT_BYTES = 20;
    private static final int MAX_READERS = 4;
    private static final int ENTRIES_PER_READER = 4;
    private static final boolean SUPPORTS_POSIX =
            FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rw-------");
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY_FILE =
            PosixFilePermissions.asFileAttribute(OWNER_ONLY);
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY_DIRECTORY =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));

    private static volatile Decrypted lastRead;

    private KeystoreSecrets() {
    }

    /**
     * Every secret of the keystore. An unchanged file is decrypted once: each entry runs its own slow key
     * derivation, and every configuration factory that looks at the stored secrets asks for all of them at boot.
     */
    static Map<String, String> readAll(URL location, char[] password) {
        Optional<FileStamp> stamp = stampOf(location);
        Decrypted known = lastRead;
        if (known != null && stamp.isPresent() && known.matches(stamp.get(), password)) {
            return known.secrets;
        }
        Map<String, String> secrets = Map.copyOf(decryptAll(location, password));
        stamp.ifPresent(read -> lastRead = new Decrypted(read, password.clone(), secrets));
        return secrets;
    }

    private static Optional<FileStamp> stampOf(URL location) {
        if (!"file".equals(location.getProtocol())) {
            return Optional.empty();
        }
        try {
            Path file = Path.of(location.toURI());
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
            return Optional.of(new FileStamp(file, attributes.size(), attributes.lastModifiedTime()));
        } catch (IOException | URISyntaxException e) {
            return Optional.empty();
        }
    }

    private record FileStamp(Path file, long size, FileTime modified) {
    }

    /** Not a record: the generated {@code toString} would print the secrets. */
    private static final class Decrypted {

        private final FileStamp stamp;
        private final char[] password;
        private final Map<String, String> secrets;

        private Decrypted(FileStamp stamp, char[] password, Map<String, String> secrets) {
            this.stamp = stamp;
            this.password = password;
            this.secrets = secrets;
        }

        boolean matches(FileStamp other, char[] otherPassword) {
            return stamp.equals(other) && Arrays.equals(password, otherPassword);
        }
    }

    private static Map<String, String> decryptAll(URL location, char[] password) {
        try (InputStream in = location.openStream()) {
            byte[] content = in.readAllBytes();
            KeyStore keyStore = open(content, password);
            List<String> aliases = Collections.list(keyStore.aliases());
            int readers = readers(aliases.size(), Runtime.getRuntime().availableProcessors());
            List<FutureTask<Map<String, String>>> others = new ArrayList<>();
            for (int reader = 1; reader < readers; reader++) {
                int offset = reader;
                FutureTask<Map<String, String>> share = new FutureTask<>(
                        () -> decrypt(open(content, password), password, aliases, offset, readers));
                Thread.ofPlatform().daemon().name("qlawkus-keystore-" + reader).start(share);
                others.add(share);
            }
            Map<String, String> secrets = new HashMap<>(decrypt(keyStore, password, aliases, 0, readers));
            for (FutureTask<Map<String, String>> share : others) {
                secrets.putAll(share.get());
            }
            return secrets;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading secrets keystore at " + location, e);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to load secrets keystore at " + location, e);
        }
    }

    /** One thread for every four entries, up to four of them: opening the store costs a thread one derivation more. */
    static int readers(int entries, int processors) {
        return Math.max(1, Math.min(Math.min(MAX_READERS, processors), Math.ceilDiv(entries, ENTRIES_PER_READER)));
    }

    /** Every {@code step}-th entry from {@code offset}. Each thread has its own store: the API promises no sharing. */
    private static Map<String, String> decrypt(KeyStore keyStore, char[] password, List<String> aliases, int offset,
            int step) throws GeneralSecurityException {
        Map<String, String> secrets = new HashMap<>();
        for (int index = offset; index < aliases.size(); index += step) {
            String alias = aliases.get(index);
            Key key = keyStore.isKeyEntry(alias) ? keyStore.getKey(alias, password) : null;
            if (key != null) {
                secrets.put(alias, new String(key.getEncoded(), StandardCharsets.UTF_8));
            }
        }
        return secrets;
    }

    private static KeyStore open(byte[] content, char[] password) throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance(TYPE);
        keyStore.load(new ByteArrayInputStream(content), password);
        return keyStore;
    }

    static List<String> aliases(Path file, char[] password) {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            KeyStore keyStore = load(file, password);
            List<String> aliases = new ArrayList<>(Collections.list(keyStore.aliases()));
            Collections.sort(aliases);
            return aliases;
        } catch (Exception e) {
            throw new IllegalStateException("Unable to list secrets keystore at " + file, e);
        }
    }

    static String read(Path file, char[] password, String alias) {
        try {
            KeyStore store = load(file, password);
            Key key = store.getKey(alias, password);
            return key == null ? null : new String(key.getEncoded(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to read secret from keystore", e);
        }
    }

    static synchronized void put(Path file, char[] password, String alias, String value) {
        try {
            KeyStore keyStore = loadOrCreate(file, password);
            KeyStore.PasswordProtection protection = new KeyStore.PasswordProtection(password);
            if (KeystorePasswordFile.generated(file, password)) {
                GeneratedPasswordProtection lowered = new GeneratedPasswordProtection(password);
                lowerDerivationCost(keyStore, password, lowered);
                protection = lowered.next();
            }
            keyStore.setEntry(alias, new KeyStore.SecretKeyEntry(secretKey(value)), protection);
            save(keyStore, file, password);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to write secret to keystore at " + file, e);
        }
    }

    /**
     * The key derivation exists to slow down guessing a password a person chose. The generated one is 256 random
     * bits, so its entries take a tenth of the JDK's 10000 rounds, which every start pays once per entry. Each
     * entry gets a salt of its own. The random source is an instance field because a static one would be seeded
     * while the native image is built.
     */
    private static final class GeneratedPasswordProtection {

        private final SecureRandom random = new SecureRandom();
        private final char[] password;

        private GeneratedPasswordProtection(char[] password) {
            this.password = password;
        }

        KeyStore.PasswordProtection next() {
            byte[] salt = new byte[SALT_BYTES];
            random.nextBytes(salt);
            return new KeyStore.PasswordProtection(password, ENTRY_ALGORITHM,
                    new PBEParameterSpec(salt, GENERATED_PASSWORD_ITERATIONS));
        }
    }

    /** Protects every secret again, so a store written by an earlier release starts faster after one write. */
    private static void lowerDerivationCost(KeyStore keyStore, char[] password,
            GeneratedPasswordProtection lowered) throws GeneralSecurityException {
        for (String alias : Collections.list(keyStore.aliases())) {
            if (keyStore.entryInstanceOf(alias, KeyStore.SecretKeyEntry.class)
                    && keyStore.getKey(alias, password) instanceof SecretKey key) {
                keyStore.setEntry(alias, new KeyStore.SecretKeyEntry(key), lowered.next());
            }
        }
    }

    private static SecretKey secretKey(String value) throws GeneralSecurityException {
        if (value.chars().allMatch(character -> character < 0x80)) {
            return SecretKeyFactory.getInstance("PBE").generateSecret(new PBEKeySpec(value.toCharArray()));
        }
        return new SecretKeySpec(value.getBytes(StandardCharsets.UTF_8), "AES");
    }

    static synchronized boolean delete(Path file, char[] password, String alias) {
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            KeyStore keyStore = load(file, password);
            if (!keyStore.containsAlias(alias)) {
                return false;
            }
            keyStore.deleteEntry(alias);
            save(keyStore, file, password);
            return true;
        } catch (Exception e) {
            throw new IllegalStateException("Unable to delete secret from keystore at " + file, e);
        }
    }

    static Path resolve(String path) {
        return Path.of(expandHome(path));
    }

    static String expandHome(String path) {
        if (path.startsWith("~")) {
            return System.getProperty("user.home") + path.substring(1);
        }
        return path;
    }

    private static KeyStore load(Path file, char[] password) throws Exception {
        KeyStore keyStore = KeyStore.getInstance(TYPE);
        try (InputStream in = Files.newInputStream(file)) {
            keyStore.load(in, password);
        }
        return keyStore;
    }

    private static KeyStore loadOrCreate(Path file, char[] password) throws Exception {
        if (Files.isRegularFile(file)) {
            return load(file, password);
        }
        KeyStore keyStore = KeyStore.getInstance(TYPE);
        keyStore.load(null, password);
        return keyStore;
    }

    private static void save(KeyStore keyStore, Path file, char[] password) throws Exception {
        try {
            write(keyStore, file, password);
        } finally {
            lastRead = null;
        }
    }

    private static void write(KeyStore keyStore, Path file, char[] password) throws Exception {
        Path absolute = file.toAbsolutePath();
        Path dir = absolute.getParent();
        byte[] bytes = serialize(keyStore, password);
        if (!SUPPORTS_POSIX) {
            createDirectories(dir, null);
            Files.write(absolute, bytes);
            return;
        }
        createDirectories(dir, OWNER_ONLY_DIRECTORY);
        if (!replacedThroughTemporaryFile(dir, absolute, bytes)) {
            Files.write(absolute, bytes);
        }
        restrictToOwner(absolute);
    }

    private static byte[] serialize(KeyStore keyStore, char[] password) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        keyStore.store(out, password);
        return out.toByteArray();
    }

    /**
     * Writes the store to an owner-only temporary file beside {@code target} and renames it over the
     * target, so a reader never sees a half-written store. Returns {@code false}, leaving the caller to
     * rewrite the file in place as the write did before, when the rename route is closed: a
     * {@code secrets.p12} bind-mounted into a container on its own sits in a directory the agent cannot
     * create files in, and the mount itself cannot be renamed over ({@code EBUSY}).
     */
    private static boolean replacedThroughTemporaryFile(Path dir, Path target, byte[] bytes) throws IOException {
        Path temp;
        try {
            temp = Files.createTempFile(dir, ".secrets", ".tmp", OWNER_ONLY_FILE);
        } catch (IOException e) {
            return false;
        }
        try {
            Files.write(temp, bytes);
            return moved(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static boolean moved(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (AtomicMoveNotSupportedException e) {
            return movedNonAtomically(source, target);
        } catch (FileSystemException e) {
            return false;
        }
    }

    private static boolean movedNonAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (FileSystemException e) {
            return false;
        }
    }

    private static void restrictToOwner(Path file) {
        try {
            Files.setPosixFilePermissions(file, OWNER_ONLY);
        } catch (IOException e) {
            Log.warnf("Secrets keystore %s was written but could not be made owner-only: %s", file, e.getMessage());
        }
    }

    private static void createDirectories(Path dir, FileAttribute<?> attribute) throws IOException {
        if (Files.isDirectory(dir)) {
            return;
        }
        if (attribute == null) {
            Files.createDirectories(dir);
        } else {
            Files.createDirectories(dir, attribute);
        }
    }
}
