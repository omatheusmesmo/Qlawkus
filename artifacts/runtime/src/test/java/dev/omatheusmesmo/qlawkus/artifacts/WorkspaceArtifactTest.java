package dev.omatheusmesmo.qlawkus.artifacts;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.WorkspaceConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tool.shell.TestSecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;

class WorkspaceArtifactTest {

    @TempDir
    Path tempDir;

    private Path workspaceRoot;
    private WorkspaceArtifact artifact;

    @BeforeEach
    void setup() throws IOException {
        workspaceRoot = tempDir.toRealPath();
        artifact = new WorkspaceArtifact(
                new WorkspaceConfinement(null, RunAsLauncher.disabled()) {
                    @Override
                    public Path getWorkspacePath() {
                        return workspaceRoot;
                    }
                },
                new WorkspaceConfig() {
                    @Override
                    public String root() {
                        return workspaceRoot.toString();
                    }

                    @Override
                    public boolean restrictToWorkspace() {
                        return true;
                    }

                    @Override
                    public String envFile() {
                        return ".qlawkus.env";
                    }
                },
                TestSecretRedactor.withSecrets(Map.of("CUSTOM_API_SECRET", "super-secret-value-123")));
    }

    @Test
    void acceptsValidPdfWithBinaryContent() throws IOException {
        byte[] binaryPdf = buildPdf(new byte[] { (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, 0x00, 0x01 });
        Files.write(workspaceRoot.resolve("report.pdf"), binaryPdf);

        WorkspaceArtifact.File result = artifact.read("report.pdf");

        assertEquals("report.pdf", result.name());
        assertEquals("application/pdf", result.mediaType());
        assertArrayEquals(binaryPdf, result.bytes());

        Files.write(workspaceRoot.resolve("SUMMARY.PDF"), binaryPdf);
        WorkspaceArtifact.File upper = artifact.read("SUMMARY.PDF");
        assertEquals("application/pdf", upper.mediaType());
    }

    @Test
    void rejectsSpoofedPdfFiles() throws IOException {
        Files.writeString(workspaceRoot.resolve("plain.pdf"), "Not a PDF at all");
        assertThrows(IllegalArgumentException.class, () -> artifact.read("plain.pdf"));

        Files.writeString(workspaceRoot.resolve("no-eof.pdf"), "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n");
        assertThrows(IllegalArgumentException.class, () -> artifact.read("no-eof.pdf"));

        Files.writeString(workspaceRoot.resolve("no-header.pdf"), "1 0 obj\n<<>>\nendobj\n%%EOF\n");
        assertThrows(IllegalArgumentException.class, () -> artifact.read("no-header.pdf"));

        byte[] pngHeader = new byte[] { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10 };
        Files.write(workspaceRoot.resolve("renamed.pdf"), pngHeader);
        assertThrows(IllegalArgumentException.class, () -> artifact.read("renamed.pdf"));

        byte[] trailingPadding = new byte[1200];
        Arrays.fill(trailingPadding, (byte) 'x');
        ByteArrayOutputStream spoofedEof = new ByteArrayOutputStream();
        spoofedEof.writeBytes("%PDF-1.4\n%%EOF\n".getBytes(StandardCharsets.US_ASCII));
        spoofedEof.writeBytes(trailingPadding);
        Files.write(workspaceRoot.resolve("early-eof.pdf"), spoofedEof.toByteArray());
        assertThrows(IllegalArgumentException.class, () -> artifact.read("early-eof.pdf"));
    }

    @Test
    void rejectsPdfContainingCredentialsOrPrivateKeys() throws IOException {
        byte[] privateKeyPdf = buildPdf(
                "-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEA".getBytes(StandardCharsets.ISO_8859_1));
        Files.write(workspaceRoot.resolve("key.pdf"), privateKeyPdf);
        var keyError = assertThrows(IllegalArgumentException.class, () -> artifact.read("key.pdf"));
        assertTrue(keyError.getMessage().contains("credential"));

        String githubToken = "ghp_" + "A1b2C3d4".repeat(5);
        byte[] tokenPdf = buildPdf(githubToken.getBytes(StandardCharsets.ISO_8859_1));
        Files.write(workspaceRoot.resolve("token.pdf"), tokenPdf);
        var tokenError = assertThrows(IllegalArgumentException.class, () -> artifact.read("token.pdf"));
        assertTrue(tokenError.getMessage().contains("credential"));

        byte[] configuredSecretPdf = buildPdf("super-secret-value-123".getBytes(StandardCharsets.ISO_8859_1));
        Files.write(workspaceRoot.resolve("secret.pdf"), configuredSecretPdf);
        var secretError = assertThrows(IllegalArgumentException.class, () -> artifact.read("secret.pdf"));
        assertTrue(secretError.getMessage().contains("credential"));
    }

    @Test
    void rejectsOversizedPdf() throws IOException {
        byte[] padding = new byte[WorkspaceArtifact.MAX_BYTES + 1];
        Arrays.fill(padding, (byte) 'a');
        byte[] oversized = buildPdf(padding);
        Files.write(workspaceRoot.resolve("large.pdf"), oversized);

        var error = assertThrows(IllegalArgumentException.class, () -> artifact.read("large.pdf"));
        assertTrue(error.getMessage().contains("2 MiB"));
    }

    @Test
    void preservesUtf8TextValidationAndMentionsPdfInUnsupportedTypeErrors() throws IOException {
        Files.writeString(workspaceRoot.resolve("notes.md"), "# Report\nDone\n");
        assertEquals("text/markdown", artifact.read("notes.md").mediaType());

        Files.write(workspaceRoot.resolve("bad-utf8.txt"), new byte[] { (byte) 0xFF, (byte) 0xFE });
        assertThrows(IllegalArgumentException.class, () -> artifact.read("bad-utf8.txt"));

        Files.write(workspaceRoot.resolve("control.txt"), new byte[] { 'a', 0x07, 'b' });
        assertThrows(IllegalArgumentException.class, () -> artifact.read("control.txt"));

        Files.writeString(workspaceRoot.resolve("notes.json"), "{}");
        var unsupported = assertThrows(IllegalArgumentException.class, () -> artifact.read("notes.json"));
        assertTrue(unsupported.getMessage().contains(".pdf"));
    }

    private static byte[] buildPdf(byte[] body) throws IOException {
        var out = new ByteArrayOutputStream();
        out.write("%PDF-1.4\n%".getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.write("\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n".getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }
}
