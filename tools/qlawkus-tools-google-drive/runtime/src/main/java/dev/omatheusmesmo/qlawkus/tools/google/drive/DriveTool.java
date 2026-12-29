package dev.omatheusmesmo.qlawkus.tools.google.drive;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;

import com.fasterxml.jackson.databind.JsonNode;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.Logged;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiDiagnostics;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiExecutor;
import dev.omatheusmesmo.qlawkus.tools.google.drive.model.DriveFile;
import dev.omatheusmesmo.qlawkus.tools.google.drive.model.DriveFileList;
import dev.omatheusmesmo.qlawkus.tools.google.drive.model.DrivePermission;
import dev.omatheusmesmo.qlawkus.tools.google.drive.model.DrivePermissionRequest;
import dev.omatheusmesmo.qlawkus.tools.google.drive.model.DriveTrashRequest;
import io.quarkus.arc.NoClassInterceptors;
import io.quarkus.logging.Log;

@QlawTool
@ApplicationScoped
@Logged
public class DriveTool implements ApprovalSummary, ConditionalTool {

    private final GoogleDriveConfig config;
    private final GoogleDriveRestClient driveClient;
    private final GoogleDriveUploadClient uploadClient;
    private final GoogleDriveDownloadClient downloadClient;
    private final GoogleApiExecutor apiExecutor;

    @Inject
    public DriveTool(GoogleDriveConfig config, @RestClient GoogleDriveRestClient driveClient,
            @RestClient GoogleDriveUploadClient uploadClient, @RestClient GoogleDriveDownloadClient downloadClient,
            GoogleApiExecutor apiExecutor) {
        this.config = config;
        this.driveClient = driveClient;
        this.uploadClient = uploadClient;
        this.downloadClient = downloadClient;
        this.apiExecutor = apiExecutor;
    }

    @Override
    @NoClassInterceptors
    public boolean isUsable() {
        return apiExecutor.connected();
    }

    @Tool("List files in Google Drive. Optionally filter by query (e.g. \"name contains 'report'\", \"mimeType='application/pdf'\").")
    public String listDriveFiles(
            @P(value = "Drive query filter, e.g. \"name contains 'report'\"", required = false) String query,
            @P(value = "Maximum number of files to return", required = false) Integer maxResults) {

        int limit = maxResults != null && maxResults > 0 ? maxResults : config.maxResults();
        String fieldsParam = "files(" + config.fields() + ")";

        try {
            DriveFileList result = apiExecutor.executeWithAuthRetry(GoogleDriveScopes.ALL,
                    () -> driveClient.listFiles(limit, query, fieldsParam));

            if (result.files() == null || result.files().isEmpty()) {
                return "No files found.";
            }

            return framed("file list", null, result.files().stream()
                    .map(this::formatFileSummary)
                    .collect(Collectors.joining("\n---\n")));
        } catch (Exception e) {
            Log.errorf(e, "Failed to list Drive files: %s", Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("list Drive files", e);
        }
    }

    @ToolAccess(AccessClass.CREATE)
    @Tool("Upload a text file to Google Drive. Provide file name and text content. To create a Google Sheet, "
            + "send CSV content with MIME type application/vnd.google-apps.spreadsheet; for a Google Doc, "
            + "application/vnd.google-apps.document.")
    public String uploadFile(
            @P("File name, e.g. 'report.txt'") String fileName,
            @P("Text content of the file") String content,
            @P(value = "MIME type (defaults to text/plain)", required = false) String mimeType) {

        try {
            DriveUploadBody body = DriveUploadBody.of(fileName, content, mimeType);

            DriveFile uploaded = apiExecutor.executeWithAuthRetry(GoogleDriveScopes.ALL, () -> uploadClient.upload("multipart",
                    config.fields(), body.contentType(), body.text().getBytes(StandardCharsets.UTF_8)));

            return "File uploaded: " + uploaded.name() + " (ID: " + uploaded.id() + ")\nLink: " + uploaded.webViewLink();
        } catch (Exception e) {
            Log.errorf(e, "Failed to upload file to Drive: %s", Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("upload file to Drive", e);
        }
    }

    @Tool("Download a text file from Google Drive by its file ID. Returns the file content.")
    public String downloadFile(
            @P("Google Drive file ID") String fileId) {

        try {
            DriveFile metadata = apiExecutor.executeWithAuthRetry(GoogleDriveScopes.ALL,
                    () -> driveClient.getFile(fileId, config.fields()));
            String content = apiExecutor.executeWithAuthRetry(GoogleDriveScopes.ALL,
                    () -> downloadClient.downloadFile(fileId, "media"));

            if (content == null || content.isBlank()) {
                return framed("file " + fileId, "The file appears to be empty or binary (cannot display as text).",
                        "File: " + metadata.name());
            }

            return framed("file " + fileId, null, "File: " + metadata.name() + "\n---\n" + content);
        } catch (Exception e) {
            Log.errorf(e, "Failed to download Drive file %s: %s", fileId, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("download Drive file", e);
        }
    }

    @Tool("Share a Google Drive file with a user. Provide file ID, email, and role (reader, writer, owner).")
    public String shareFile(
            @P("Google Drive file ID") String fileId,
            @P("Email address of the user to share with") String email,
            @P(value = "Permission role: reader, writer, or owner", required = false) String role) {

        String permissionRole = role != null && !role.isBlank() ? role : "reader";

        try {
            DrivePermission permission = apiExecutor.executeWithAuthRetry(GoogleDriveScopes.ALL,
                    () -> driveClient.createPermission(fileId, new DrivePermissionRequest("user", permissionRole, email),
                            "id,emailAddress,role"));
            return "File shared with " + permission.emailAddress() + " as " + permission.role();
        } catch (Exception e) {
            Log.errorf(e, "Failed to share Drive file %s: %s", fileId, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("share Drive file", e);
        }
    }

    @Tool("Move a Google Drive file to the trash. The file is not deleted: it can be restored with untrashFile or from the Drive trash.")
    public String trashFile(
            @P("Google Drive file ID") String fileId) {

        try {
            DriveFile file = apiExecutor.executeWithAuthRetry(GoogleDriveScopes.ALL,
                    () -> driveClient.updateFile(fileId, new DriveTrashRequest(true), "id,name,trashed"));
            return framed("file " + fileId, "Moved to trash.", "File: " + file.name());
        } catch (Exception e) {
            Log.errorf(e, "Failed to trash Drive file %s: %s", fileId, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("trash Drive file", e);
        }
    }

    @Tool("Restore a Google Drive file from the trash by its file ID.")
    public String untrashFile(
            @P("Google Drive file ID") String fileId) {

        try {
            DriveFile file = apiExecutor.executeWithAuthRetry(GoogleDriveScopes.ALL,
                    () -> driveClient.updateFile(fileId, new DriveTrashRequest(false), "id,name,trashed"));
            return framed("file " + fileId, "Restored from trash.", "File: " + file.name());
        } catch (Exception e) {
            Log.errorf(e, "Failed to untrash Drive file %s: %s", fileId, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("untrash Drive file", e);
        }
    }

    private static String framed(String source, String preamble, String body) {
        return UntrustedFrame.render("drive", source, preamble, body, UntrustedFrame.MAX_CHARS);
    }

    private String formatFileSummary(DriveFile file) {
        String size = file.size() != null ? file.size() + " bytes" : "N/A";
        return String.format("%s (%s) | Type: %s | Modified: %s | Size: %s\nLink: %s",
                file.name(), file.id(), file.mimeType(), file.modifiedTime(), size,
                file.webViewLink() != null ? file.webViewLink() : "N/A");
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return DriveSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return DriveSummaries.TABLE.describe(toolName, arguments, language);
    }
}
