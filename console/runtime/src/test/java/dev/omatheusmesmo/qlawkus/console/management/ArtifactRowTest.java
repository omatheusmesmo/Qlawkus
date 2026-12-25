package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.artifact.ArtifactHandle;

class ArtifactRowTest {

    private static final Instant EXPIRES = Instant.parse("2026-12-15T10:00:00Z");

    private static ArtifactHandle handle(int size) {
        return new ArtifactHandle(UUID.fromString("00000000-0000-0000-0000-000000000001"), "report.csv", "text/csv",
                size, EXPIRES.minusSeconds(86_400), EXPIRES);
    }

    @Test
    void sizesReadInBytesKibibytesOrMebibytes() {
        assertEquals("512 B", ArtifactRow.from(handle(512)).size());
        assertEquals("1.5 KiB", ArtifactRow.from(handle(1536)).size());
        assertEquals("2.0 MiB", ArtifactRow.from(handle(2 * 1024 * 1024)).size());
    }

    @Test
    void expiryIsShownInUtcInTheSameFormatAsTheMemoryPage() {
        assertEquals("2026-12-15 10:00 UTC", ArtifactRow.from(handle(10)).expires());
    }
}
