package dev.omatheusmesmo.qlawkus.artifacts;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.config.WorkspaceConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.ConfinedFileRead;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;

@ApplicationScoped
class WorkspaceArtifact {

    static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final String PDF_MEDIA_TYPE = "application/pdf";
    private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PDF_EOF = "%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern SAFE_NAME = Pattern.compile("[\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} _.-]{0,127}");
    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----");

    private final WorkspaceConfinement workspace;
    private final WorkspaceConfig workspaceConfig;
    private final SecretRedactor redactor;

    WorkspaceArtifact(WorkspaceConfinement workspace, WorkspaceConfig workspaceConfig, SecretRedactor redactor) {
        this.workspace = workspace;
        this.workspaceConfig = workspaceConfig;
        this.redactor = redactor;
    }

    File read(String input) throws IOException {
        if (input == null || input.isBlank() || input.length() > 4096) {
            throw new IllegalArgumentException("Give a Markdown, text, CSV or PDF file in the workspace.");
        }
        Path root = workspace.getWorkspacePath();
        Path requested;
        try {
            requested = Path.of(input);
        } catch (IllegalArgumentException invalidPath) {
            throw new IllegalArgumentException("Give a valid workspace path.");
        }
        Path file = root.resolve(requested).normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("The artifact must be inside the workspace.");
        }
        if (file.equals(root) || file.getNameCount() > 128 || !file.equals(root.resolve(requested))) {
            throw new IllegalArgumentException("The artifact must be inside the workspace.");
        }
        for (Path segment : root.relativize(file)) {
            if (segment.toString().startsWith(".")) {
                throw new IllegalArgumentException("Hidden workspace files cannot be registered.");
            }
        }
        if (file.equals(root.resolve(workspaceConfig.envFile()).normalize())) {
            throw new IllegalArgumentException("Workspace environment files cannot be registered.");
        }

        String name = file.getFileName().toString();
        if (!SAFE_NAME.matcher(name).matches() || !name.equals(redactor.redact(name))) {
            throw new IllegalArgumentException("Give the artifact a safe file name.");
        }
        String mediaType = mediaType(name);
        BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile()) {
            throw new IllegalArgumentException("Give a regular workspace file.");
        }
        if (attributes.size() > MAX_BYTES) {
            throw new IllegalArgumentException("The artifact exceeds 2 MiB.");
        }
        byte[] bytes;
        try (var stream = ConfinedFileRead.open(file, () -> {
        })) {
            bytes = stream.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("The artifact exceeds 2 MiB.");
        }
        String contentToInspect;
        if (PDF_MEDIA_TYPE.equals(mediaType)) {
            if (!isValidPdf(bytes)) {
                throw new IllegalArgumentException("The artifact must be a valid PDF file.");
            }
            contentToInspect = new String(bytes, StandardCharsets.ISO_8859_1);
        } else {
            contentToInspect = decode(bytes);
            if (contentToInspect.chars().anyMatch(ch -> Character.isISOControl(ch) && ch != '\n' && ch != '\r' && ch != '\t')) {
                throw new IllegalArgumentException("The artifact must contain plain UTF-8 text.");
            }
        }
        if (!contentToInspect.equals(redactor.redact(contentToInspect)) || PRIVATE_KEY.matcher(contentToInspect).find()) {
            throw new IllegalArgumentException("The file contains a credential pattern and was refused.");
        }
        return new File(name, mediaType, bytes);
    }

    private static String mediaType(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".md")) {
            return "text/markdown";
        }
        if (lower.endsWith(".txt")) {
            return "text/plain";
        }
        if (lower.endsWith(".csv")) {
            return "text/csv";
        }
        if (lower.endsWith(".pdf")) {
            return PDF_MEDIA_TYPE;
        }
        throw new IllegalArgumentException("Supported artifact types are .md, .txt, .csv and .pdf.");
    }

    private static boolean isValidPdf(byte[] bytes) {
        if (!startsWith(bytes, PDF_HEADER)) {
            return false;
        }
        int searchStart = Math.max(PDF_HEADER.length, bytes.length - 1024);
        for (int i = searchStart; i <= bytes.length - PDF_EOF.length; i++) {
            if (Arrays.equals(bytes, i, i + PDF_EOF.length, PDF_EOF, 0, PDF_EOF.length)) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return bytes.length >= prefix.length
                && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("The artifact must contain plain UTF-8 text.");
        }
    }

    record File(String name, String mediaType, byte[] bytes) {

        @Override
        public boolean equals(Object other) {
            return other instanceof File(String otherName, String otherMediaType, byte[] otherBytes)
                    && Objects.equals(name, otherName)
                    && Objects.equals(mediaType, otherMediaType)
                    && Arrays.equals(bytes, otherBytes);
        }

        @Override
        public int hashCode() {
            return Objects.hash(name, mediaType, Arrays.hashCode(bytes));
        }

        /** The size only, so a log line never carries the content. */
        @Override
        public String toString() {
            return "File[name=" + name
                    + ", mediaType=" + mediaType
                    + ", bytes=" + (bytes == null ? 0 : bytes.length) + " bytes" + "]";
        }
    }
}
