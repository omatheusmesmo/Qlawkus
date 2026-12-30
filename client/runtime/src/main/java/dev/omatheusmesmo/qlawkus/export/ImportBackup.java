package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;

/** Exports the agent to a file of its own before a replacement takes anything away. */
@ApplicationScoped
class ImportBackup {

    static final String DIRECTORY = "exports";

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC);

    private final ExportService export;
    private final Path folder;

    @Inject
    ImportBackup(ExportService export, AgentConfig config) {
        this(export, Path.of(config.state().root(), DIRECTORY));
    }

    ImportBackup(ExportService export, Path folder) {
        this.export = export;
        this.folder = folder;
    }

    /** Only the owner of the process reads it, because it holds the conversations too. */
    Path write() throws IOException {
        Files.createDirectories(folder);
        Path partial = Files.createTempFile(folder, "before-import", ".part");
        try {
            try (OutputStream out = Files.newOutputStream(partial)) {
                export.write(out, Set.of(ConversationsExport.NAME));
            }
            return Files.move(partial, folder.resolve("before-import-" + TIME.format(Instant.now()) + ".zip"));
        } finally {
            Files.deleteIfExists(partial);
        }
    }
}
