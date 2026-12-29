package dev.omatheusmesmo.qlawkus.tools.google.storage;

import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.Logged;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ToolEgress;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiDiagnostics;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiExecutor;
import dev.omatheusmesmo.qlawkus.tools.google.storage.model.StorageBucket;
import dev.omatheusmesmo.qlawkus.tools.google.storage.model.StorageBucketList;
import dev.omatheusmesmo.qlawkus.tools.google.storage.model.StorageObject;
import io.quarkus.arc.NoClassInterceptors;
import io.quarkus.logging.Log;

@QlawTool
@ApplicationScoped
@Logged
public class StorageTool implements ConditionalTool {

    private final GoogleStorageConfig config;
    private final GoogleStorageRestClient storageClient;
    private final GoogleStorageDownloadClient downloadClient;
    private final GoogleApiExecutor apiExecutor;

    @Inject
    public StorageTool(GoogleStorageConfig config, @RestClient GoogleStorageRestClient storageClient,
            @RestClient GoogleStorageDownloadClient downloadClient, GoogleApiExecutor apiExecutor) {
        this.config = config;
        this.storageClient = storageClient;
        this.downloadClient = downloadClient;
        this.apiExecutor = apiExecutor;
    }

    @Override
    @NoClassInterceptors
    public boolean isUsable() {
        return apiExecutor.connected();
    }

    @Tool("List Google Cloud Storage buckets for a project. Requires project ID.")
    public String listBuckets(
            @P(value = "Google Cloud project ID", required = false) String projectId) {

        String project = projectId != null && !projectId.isBlank() ? projectId : config.projectId().orElse(null);

        if (project == null || project.isBlank()) {
            return "Error: projectId is required. Set qlawkus.google.storage.projectId or pass it as parameter.";
        }

        try {
            StorageBucketList result = apiExecutor.executeWithAuthRetry(GoogleStorageScopes.ALL,
                    () -> storageClient.listBuckets(project));

            if (result.items() == null || result.items().isEmpty()) {
                return "No buckets found for project " + project + ".";
            }

            return result.items().stream()
                    .map(this::formatBucketSummary)
                    .collect(Collectors.joining("\n---\n"));
        } catch (Exception e) {
            Log.errorf(e, "Failed to list GCS buckets for project %s: %s", project, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("list GCS buckets", e);
        }
    }

    @ToolAccess(AccessClass.UPDATE)
    @Tool("Upload a text object to a Google Cloud Storage bucket. Provide bucket name, object name, and text content.")
    @ToolEgress
    public String uploadObject(
            @P("GCS bucket name") String bucketName,
            @P("Object name (key), e.g. 'reports/daily.txt'") String objectName,
            @P("Text content to upload") String content) {

        try {
            StorageObject uploaded = apiExecutor.executeWithAuthRetry(GoogleStorageScopes.ALL,
                    () -> storageClient.uploadObject(bucketName, "media", objectName, content));

            return "Object uploaded: " + uploaded.name() + " to bucket " + uploaded.bucket()
                    + " (" + uploaded.size() + " bytes)";
        } catch (Exception e) {
            Log.errorf(e, "Failed to upload object %s to bucket %s: %s", objectName, bucketName, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("upload GCS object", e);
        }
    }

    @Tool("Download a text object from a Google Cloud Storage bucket. Returns the object content.")
    public String downloadObject(
            @P("GCS bucket name") String bucketName,
            @P("Object name (key) to download") String objectName) {

        try {
            StorageObject metadata = apiExecutor.executeWithAuthRetry(GoogleStorageScopes.ALL,
                    () -> storageClient.getObjectMetadata(bucketName, objectName));
            String content = apiExecutor.executeWithAuthRetry(GoogleStorageScopes.ALL,
                    () -> downloadClient.downloadObject(bucketName, objectName, "media"));

            if (content == null || content.isBlank()) {
                return "Object '" + objectName + "' appears to be empty or binary (cannot display as text).";
            }

            return UntrustedFrame.render("storage", bucketName + "/" + objectName, null,
                    "Object: " + metadata.name() + " | Bucket: " + metadata.bucket()
                            + " | Size: " + metadata.size() + " bytes\n---\n" + content,
                    UntrustedFrame.MAX_CHARS);
        } catch (Exception e) {
            Log.errorf(e, "Failed to download object %s from bucket %s: %s", objectName, bucketName, Problems.describe(e));
            return GoogleApiDiagnostics.diagnose("download GCS object", e);
        }
    }

    private String formatBucketSummary(StorageBucket bucket) {
        return String.format("%s | Location: %s | Class: %s | Created: %s",
                bucket.name(), bucket.location(), bucket.storageClass(), bucket.created());
    }
}
