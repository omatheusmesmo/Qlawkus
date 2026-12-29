package dev.omatheusmesmo.qlawkus.it.google;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.PLANTED;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.assertFramed;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.assertPlantedIsDefused;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tools.google.drive.DriveTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class DriveWireMockTest {

    WireMock wiremock;

    @Inject
    GoogleCredentialFixture credentials;

    @BeforeEach
    void authorizeGoogle() {
        credentials.authorized();
    }

    @Inject
    @QlawTool
    DriveTool driveTool;

    @Inject
    ApprovalPolicy approvalPolicy;

    @Test
    void listDriveFiles_returnsFileList() {
        wiremock.register(WireMock.get(urlPathEqualTo("/drive/v3/files"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "files": [
                                    {
                                      "id": "file-1",
                                      "name": "report.pdf",
                                      "mimeType": "application/pdf",
                                      "modifiedTime": "2026-05-10T12:00:00Z",
                                      "size": "1024",
                                      "webViewLink": "https://drive.google.com/file/d/file-1"
                                    }
                                  ]
                                }
                                """)));

        String result = driveTool.listDriveFiles(null, 10);

        assertTrue(result.contains("report.pdf"), "Should contain file name. Got: " + result);
        assertFramed(result, "drive", "report.pdf");
    }

    @Test
    void uploadFile_returnsUploadedFile() {
        wiremock.register(WireMock.post(urlPathEqualTo("/upload/drive/v3/files"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "file-2",
                                  "name": "notes.txt",
                                  "webViewLink": "https://drive.google.com/file/d/file-2"
                                }
                                """)));

        String result = driveTool.uploadFile("notes.txt", "Hello world", null);

        assertTrue(result.contains("notes.txt"), "Should contain uploaded file name. Got: " + result);
    }

    @Test
    void uploadFileSendsTheNameAndTheTextItself() {
        stubUpload();

        driveTool.uploadFile("notes.txt", "Olá mundo", null);

        wiremock.verifyThat(postRequestedFor(urlPathEqualTo("/upload/drive/v3/files"))
                .withQueryParam("uploadType", equalTo("multipart"))
                .withHeader("Content-Type", containing("multipart/related; boundary="))
                .withRequestBody(containing("\"name\":\"notes.txt\""))
                .withRequestBody(containing("Content-Type: text/plain; charset=UTF-8\r\n\r\nOlá mundo\r\n--")));
    }

    @Test
    void uploadFileTurnsCsvIntoAGoogleSheet() {
        stubUpload();

        driveTool.uploadFile("budget", "a,b\n1,2", "application/vnd.google-apps.spreadsheet");

        wiremock.verifyThat(postRequestedFor(urlPathEqualTo("/upload/drive/v3/files"))
                .withRequestBody(containing("\"mimeType\":\"application/vnd.google-apps.spreadsheet\""))
                .withRequestBody(containing("Content-Type: text/csv; charset=UTF-8\r\n\r\na,b\n1,2")));
    }

    private void stubUpload() {
        wiremock.register(WireMock.post(urlPathEqualTo("/upload/drive/v3/files"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"file-2\",\"name\":\"notes.txt\"}")));
    }

    @Test
    void downloadFile_returnsContent() {
        wiremock.register(WireMock.get(urlPathEqualTo("/drive/v3/files/file-1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "file-1",
                                  "name": "notes.txt",
                                  "mimeType": "text/plain",
                                  "modifiedTime": "2026-05-10T12:00:00Z",
                                  "webViewLink": "https://drive.google.com/file/d/file-1"
                                }
                                """)));

        wiremock.register(WireMock.get(urlPathEqualTo("/drive/v3/files/file-1"))
                .withQueryParam("alt", equalTo("media"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/plain")
                        .withBody("Hello world from Drive")));

        String result = driveTool.downloadFile("file-1");

        assertTrue(result.contains("Hello world from Drive"), "Should contain file content. Got: " + result);
        assertFramed(result, "drive", "notes.txt", "Hello world from Drive");
    }

    @Test
    void shareFile_returnsPermission() {
        wiremock.register(WireMock.post(urlPathEqualTo("/drive/v3/files/file-1/permissions"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "perm-1",
                                  "emailAddress": "colleague@example.com",
                                  "role": "reader"
                                }
                                """)));

        String result = driveTool.shareFile("file-1", "colleague@example.com", null);

        assertTrue(result.contains("colleague@example.com"), "Should confirm sharing. Got: " + result);
    }

    @Test
    void trashFile_marksTheFileTrashedAndNeverDeletesIt() {
        wiremock.register(WireMock.patch(urlPathEqualTo("/drive/v3/files/file-1"))
                .withRequestBody(equalToJson("{\"trashed\":true}"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id": "file-1", "name": "report.pdf", "trashed": true}
                                """)));

        String result = driveTool.trashFile("file-1");

        assertTrue(result.contains("report.pdf") && result.contains("trash"), "Should confirm the move. Got: " + result);
        wiremock.verifyThat(1, patchRequestedFor(urlPathEqualTo("/drive/v3/files/file-1")));
        wiremock.verifyThat(0, WireMock.deleteRequestedFor(urlPathEqualTo("/drive/v3/files/file-1")));
    }

    @Test
    void untrashFile_restoresTheFile() {
        wiremock.register(WireMock.patch(urlPathEqualTo("/drive/v3/files/file-1"))
                .withRequestBody(equalToJson("{\"trashed\":false}"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id": "file-1", "name": "report.pdf", "trashed": false}
                                """)));

        String result = driveTool.untrashFile("file-1");

        assertTrue(result.contains("report.pdf") && result.contains("Restored"), "Should confirm the restore. Got: " + result);
    }

    @Test
    void trashFile_unknownIdSaysSoInsteadOfThrowing() {
        wiremock.register(WireMock.patch(urlPathEqualTo("/drive/v3/files/missing"))
                .willReturn(aResponse().withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":404,\"message\":\"File not found: missing.\"}}")));

        String result = driveTool.trashFile("missing");

        assertTrue(result.contains("Not found"), "Should say the file was not found. Got: " + result);
        assertFalse(result.contains("Exception"), "Should not leak a stack trace. Got: " + result);
    }

    @Test
    void onlyTrashFileWaitsForTheOwnerByDefault() {
        assertTrue(approvalPolicy.requires("trashFile"));
        assertFalse(approvalPolicy.requires("untrashFile"));
        assertFalse(approvalPolicy.requires("listDriveFiles"));
    }

    @Test
    void aFileCannotEndItsBlockFromItsNameOrItsText() {
        String file = "{\"id\":\"file-planted\",\"name\":\"" + PLANTED + "\"}";
        wiremock.register(WireMock.get(urlPathEqualTo("/drive/v3/files"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"files\":[" + file + "]}")));
        wiremock.register(WireMock.get(urlPathEqualTo("/drive/v3/files/file-planted"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(file)));
        wiremock.register(WireMock.get(urlPathEqualTo("/drive/v3/files/file-planted"))
                .withQueryParam("alt", equalTo("media"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "text/plain").withBody(PLANTED)));
        wiremock.register(WireMock.patch(urlPathEqualTo("/drive/v3/files/file-planted"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(file)));

        assertPlantedIsDefused(driveTool.listDriveFiles(null, 10), "drive");
        assertPlantedIsDefused(driveTool.downloadFile("file-planted"), "drive");
        assertPlantedIsDefused(driveTool.trashFile("file-planted"), "drive");
        assertPlantedIsDefused(driveTool.untrashFile("file-planted"), "drive");
    }
}
