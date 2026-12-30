package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import tools.jackson.databind.JsonNode;

/**
 * An archive that is checked whole before a part reads any of it. Nothing is ever extracted to a path the archive names,
 * and the sizes it declares are not believed: every entry is read and counted.
 */
final class ImportSource implements AutoCloseable {

    /** What an archive may hold once it is unpacked. */
    record Limits(int entries, long entryBytes, long totalBytes) {

        static final Limits DEFAULT = new Limits(20_000, 64L << 20, 512L << 20);
    }

    private final ZipFile zip;
    private final Limits limits;
    private final Set<String> names = new LinkedHashSet<>();
    private final JsonNode manifest;

    private ImportSource(ZipFile zip, Limits limits) throws IOException {
        this.zip = zip;
        this.limits = limits;
        checkNames();
        checkSizes();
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
        ZipFile zip;
        try {
            zip = new ZipFile(file.toFile());
        } catch (ZipException e) {
            throw new ImportRefusedException("This is not a zip archive that can be read.");
        }
        try {
            return new ImportSource(zip, limits);
        } catch (IOException | RuntimeException e) {
            zip.close();
            throw e;
        }
    }

    Set<String> names() {
        return Collections.unmodifiableSet(names);
    }

    JsonNode manifest() {
        return manifest;
    }

    Optional<byte[]> read(String name) throws IOException {
        if (!names.contains(name)) {
            return Optional.empty();
        }
        try (InputStream in = zip.getInputStream(zip.getEntry(name))) {
            return Optional.of(in.readNBytes((int) limits.entryBytes()));
        }
    }

    private void checkNames() {
        if (zip.size() > limits.entries()) {
            throw new ImportRefusedException("The archive has more than " + limits.entries() + " entries.");
        }
        for (ZipEntry entry : Collections.list(zip.entries())) {
            String name = entry.getName();
            String path = entry.isDirectory() ? name.substring(0, name.length() - 1) : name;
            if (path.contains("\\") || List.of(path.split("/", -1)).stream()
                    .anyMatch(part -> part.isEmpty() || part.equals("..") || part.equals("."))) {
                throw new ImportRefusedException("The archive has an entry with a path that is not safe.");
            }
            if (!entry.isDirectory() && !names.add(name)) {
                throw new ImportRefusedException("The archive has two entries with the same name.");
            }
        }
    }

    private void checkSizes() throws IOException {
        byte[] buffer = new byte[8192];
        long total = 0;
        for (String name : names) {
            long size = 0;
            try (InputStream in = zip.getInputStream(zip.getEntry(name))) {
                for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                    size += read;
                    total += read;
                    if (size > limits.entryBytes() || total > limits.totalBytes()) {
                        throw new ImportRefusedException("The archive is too large once it is unpacked.");
                    }
                }
            } catch (ZipException e) {
                throw new ImportRefusedException("The archive is damaged.");
            }
        }
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }
}
