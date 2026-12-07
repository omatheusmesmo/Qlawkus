package dev.omatheusmesmo.qlawkus.tools.google.drive;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The {@code multipart/related} body of a Drive upload: the file metadata, then the text itself. Asking
 * for a Google Workspace type makes Drive convert the text, from CSV for a spreadsheet.
 */
record DriveUploadBody(String contentType, byte[] bytes) {

    private static final String WORKSPACE_PREFIX = "application/vnd.google-apps.";
    private static final String SPREADSHEET = WORKSPACE_PREFIX + "spreadsheet";
    private static final String PLAIN_TEXT = "text/plain";
    private static final Pattern MIME_TYPE = Pattern.compile("[\\w.+-]+/[\\w.+-]+");

    static DriveUploadBody of(String fileName, String content, String requestedType) {
        String type = requestedType != null && MIME_TYPE.matcher(requestedType).matches() ? requestedType : PLAIN_TEXT;
        String mediaType = type;
        if (type.startsWith(WORKSPACE_PREFIX)) {
            mediaType = SPREADSHEET.equals(type) ? "text/csv" : PLAIN_TEXT;
        }
        String boundary = "qlawkus-" + UUID.randomUUID();
        String metadata = JsonNodeFactory.instance.objectNode().put("name", fileName).put("mimeType", type).toString();
        String body = "--" + boundary + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                + metadata + "\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Type: " + mediaType + "; charset=UTF-8\r\n\r\n"
                + content + "\r\n"
                + "--" + boundary + "--\r\n";
        return new DriveUploadBody("multipart/related; boundary=" + boundary, body.getBytes(StandardCharsets.UTF_8));
    }
}
