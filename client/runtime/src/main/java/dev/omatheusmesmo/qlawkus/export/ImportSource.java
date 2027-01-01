package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/** An archive this product exported, in a format this release reads. */
final class ImportSource implements AutoCloseable {

    /** What an archive may hold once it is unpacked. */
    record Limits(int entries, long entryBytes, long totalBytes) {

        static final Limits DEFAULT = new Limits(20_000, 64L << 20, 512L << 20);
    }

    private final SafeArchive archive;
    private final JsonNode manifest;

    private ImportSource(SafeArchive archive) throws IOException {
        this.archive = archive;
        manifest = ImportEntries.all(this).json(ExportService.MANIFEST).orElseThrow(() -> new ImportRefusedException(
                "The archive has no " + ExportService.MANIFEST + ", so it is not a whole export."));
        int version = manifest.path("formatVersion").asInt(0);
        if (version < 1) {
            throw new ImportRefusedException("The " + ExportService.MANIFEST + " has no format version.");
        }
        if (version > ExportService.FORMAT_VERSION) {
            throw new ImportRefusedException("The archive has format version " + version + " and this release reads up to "
                    + ExportService.FORMAT_VERSION + ". Update Qlawkus first.");
        }
    }

    /**
     * @throws ImportRefusedException when the archive is not whole, not safe or from a newer release
     */
    static ImportSource open(Path file, Limits limits) throws IOException {
        if (ArchiveCipher.isEncrypted(file)) {
            throw new ImportRefusedException("This archive is encrypted. Send it as multipart/form-data with its passphrase.");
        }
        SafeArchive archive = SafeArchive.open(file, limits);
        try {
            return new ImportSource(archive);
        } catch (IOException | RuntimeException e) {
            archive.close();
            throw e;
        }
    }

    Set<String> names() {
        return archive.names();
    }

    JsonNode manifest() {
        return manifest;
    }

    Optional<byte[]> read(String name) throws IOException {
        return archive.read(name);
    }

    @Override
    public void close() throws IOException {
        archive.close();
    }
}
