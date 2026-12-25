package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import dev.omatheusmesmo.qlawkus.artifact.ArtifactHandle;
import io.quarkus.qute.TemplateData;

/**
 * View model for one saved file on {@code /console/artifacts}: the name and type, the size in a readable unit
 * and the expiry in UTC, next to the download link the owner follows.
 */
@TemplateData
public record ArtifactRow(String name, String mediaType, String size, String expires, String downloadUrl) {

    private static final long KIB = 1024;
    private static final long MIB = KIB * KIB;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneOffset.UTC);

    public static ArtifactRow from(ArtifactHandle handle) {
        return new ArtifactRow(handle.name(), handle.mediaType(), readableSize(handle.size()),
                WHEN.format(handle.expiresAt()) + " UTC", handle.downloadUrl());
    }

    private static String readableSize(long bytes) {
        if (bytes < KIB) {
            return bytes + " B";
        }
        if (bytes < MIB) {
            return String.format(Locale.ROOT, "%.1f KiB", bytes / (double) KIB);
        }
        return String.format(Locale.ROOT, "%.1f MiB", bytes / (double) MIB);
    }
}
