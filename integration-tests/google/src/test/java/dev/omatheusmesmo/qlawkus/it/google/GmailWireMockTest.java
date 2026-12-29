package dev.omatheusmesmo.qlawkus.it.google;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.PLANTED;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.assertFramed;
import static dev.omatheusmesmo.qlawkus.it.google.Framed.assertPlantedIsDefused;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tools.google.gmail.GmailTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
class GmailWireMockTest {

    private static final Pattern ENCODED_WORD = Pattern.compile("=\\?UTF-8\\?B\\?([A-Za-z0-9+/=]+)\\?=");

    WireMock wiremock;

    @Inject
    GoogleCredentialFixture credentials;

    @Inject
    @QlawTool
    GmailTool gmailTool;

    @BeforeEach
    void stubListAndMessage() {
        credentials.authorized();
        wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "messages": [{ "id": "msg-1" }]
                                }
                                """)));

        wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages/msg-1"))
                .withQueryParam("format", equalTo("metadata"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "msg-1",
                                  "snippet": "Please review the Q3 report",
                                  "payload": {
                                    "headers": [
                                      { "name": "Subject", "value": "Weekly Update" },
                                      { "name": "From", "value": "boss@example.com" },
                                      { "name": "Date", "value": "Mon, 10 May 2026 09:00:00 -0300" }
                                    ]
                                  }
                                }
                                """)));
    }

    @Test
    void listEmails_returnsMessageSummaries() {
        String result = gmailTool.listEmails(null, 5);

        assertTrue(result.contains("Weekly Update"), "Should contain email subject. Got: " + result);
        assertTrue(result.contains("boss@example.com"), "Should contain sender. Got: " + result);
        assertFramed(result, "gmail", "Weekly Update", "boss@example.com", "Please review the Q3 report");
    }

    @Test
    void searchEmails_returnsFilteredMessages() {
        String result = gmailTool.searchEmails("subject:update", 5);

        assertTrue(result.contains("Weekly Update"), "Should contain search result. Got: " + result);
    }

    @Test
    void getEmail_returnsFullContent() {
        wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages/msg-2"))
                .withQueryParam("format", equalTo("full"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "msg-2",
                                  "snippet": "This is the full email",
                                  "payload": {
                                    "headers": [
                                      { "name": "Subject", "value": "Full Email Test" },
                                      { "name": "From", "value": "alice@example.com" },
                                      { "name": "Date", "value": "Tue, 11 May 2026 14:00:00 -0300" }
                                    ],
                                    "body": {
                                      "data": "VGhpcyBpcyB0aGUgZnVsbCBlbWFpbCBib2R5"
                                    }
                                  }
                                }
                                """)));

        String result = gmailTool.getEmail("msg-2");

        assertTrue(result.contains("Full Email Test"), "Should contain subject. Got: " + result);
        assertTrue(result.contains("alice@example.com"), "Should contain sender. Got: " + result);
        assertTrue(result.contains("This is the full email body"), "Should contain decoded body. Got: " + result);
        assertFramed(result, "gmail", "Full Email Test", "alice@example.com", "This is the full email body");
    }

    @Test
    void sendEmail_returnsSuccess() {
        wiremock.register(WireMock.post(urlPathEqualTo("/gmail/v1/users/me/messages/send"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{ \"id\": \"sent-1\", \"labelIds\": [\"SENT\"] }")));

        String result = gmailTool.sendEmail("team@example.com", "Test Subject", "Hello team");

        assertTrue(result.contains("Email sent"), "Should confirm email sent. Got: " + result);
    }

    @Test
    void replyToEmail_returnsSuccess() {
        wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages/msg-3"))
                .withQueryParam("format", equalTo("metadata"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                    "id": "msg-3",
                                    "threadId": "thread-abc",
                                    "snippet": "Original message",
                                    "payload": {
                                        "headers": [
                                            { "name": "Subject", "value": "Hello" },
                                            { "name": "From", "value": "bob@example.com" },
                                            { "name": "Date", "value": "Wed, 12 May 2026 10:00:00 -0300" }
                                        ]
                                    }
                                }
                                """)));

        wiremock.register(WireMock.post(urlPathEqualTo("/gmail/v1/users/me/messages/send"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{ \"id\": \"reply-1\" }")));

        String result = gmailTool.replyToEmail("msg-3", "Thanks!", false);

        assertTrue(result.contains("Reply sent"), "Should confirm reply sent. Got: " + result);
        assertTrue(result.contains("bob@example.com"), "Should address original sender. Got: " + result);
    }

    @Test
    void replyToEmail_replyAll_includesAllRecipients() {
        wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages/msg-3b"))
                .withQueryParam("format", equalTo("metadata"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "msg-3b",
                                  "threadId": "thread-def",
                                  "snippet": "Team update",
                                  "payload": {
                                    "headers": [
                                      { "name": "Subject", "value": "Team update" },
                                      { "name": "From", "value": "alice@example.com" },
                                      { "name": "To", "value": "bob@example.com, carol@example.com" },
                                      { "name": "Cc", "value": "dan@example.com" },
                                      { "name": "Date", "value": "Wed, 12 May 2026 10:00:00 -0300" }
                                    ]
                                  }
                                }
                                """)));

        wiremock.register(WireMock.post(urlPathEqualTo("/gmail/v1/users/me/messages/send"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{ \"id\": \"reply-2\" }")));

        String result = gmailTool.replyToEmail("msg-3b", "Noted!", true);

        assertTrue(result.contains("Reply sent"), "Should confirm reply sent. Got: " + result);
        assertTrue(result.contains("alice@example.com"), "Should include sender. Got: " + result);
        assertTrue(result.contains("bob@example.com"), "Should include To recipients. Got: " + result);
        assertTrue(result.contains("dan@example.com"), "Should include Cc recipients. Got: " + result);
    }

    @Test
    void trashEmail_returnsSuccess() {
        wiremock.register(WireMock.post(urlPathEqualTo("/gmail/v1/users/me/messages/msg-4/trash"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{ \"id\": \"msg-4\", \"labelIds\": [\"TRASH\"] }")));

        String result = gmailTool.trashEmail("msg-4");

        assertTrue(result.contains("moved to trash"), "Should confirm trashed. Got: " + result);
    }

    @Test
    void modifyEmailLabels_returnsSuccess() {
        wiremock.register(WireMock.post(urlPathEqualTo("/gmail/v1/users/me/messages/msg-5/modify"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{ \"id\": \"msg-5\" }")));

        String result = gmailTool.modifyEmailLabels("msg-5", null, List.of("UNREAD"));

        assertTrue(result.contains("Labels updated"), "Should confirm label update. Got: " + result);
        assertTrue(result.contains("UNREAD"), "Should mention removed label. Got: " + result);
    }

    @Test
    void createEmailDraft_createsDraftAndNeverSends() throws Exception {
        stubDraftCreation();
        wiremock.resetRequests();

        String result = gmailTool.createEmailDraft("landlord@example.com", "Rent question", "Can we talk about May rent?",
                null);

        assertTrue(result.contains("draft-1"), "Should return the draft id. Got: " + result);
        assertTrue(result.contains("NOT sent"), "Should say the draft was not sent. Got: " + result);
        assertNoSend();

        JsonNode message = singleDraftRequest().path("message");
        assertFalse(message.has("threadId"), "A new draft must not carry a thread id. Got: " + message);

        String mime = decodeMime(message.path("raw").asText());
        assertTrue(mime.contains("To: landlord@example.com"), "Should address the recipient. Got: " + mime);
        assertTrue(mime.contains("Subject: Rent question"), "Should carry the subject. Got: " + mime);
        assertTrue(mime.contains("Can we talk about May rent?"), "Should carry the body. Got: " + mime);
        assertFalse(mime.contains("In-Reply-To"), "A new draft must not claim to be a reply. Got: " + mime);
    }

    @Test
    void createEmailDraft_replyCarriesThreadAndReplyHeaders() throws Exception {
        wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages/msg-draft-1"))
                .withQueryParam("format", equalTo("metadata"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "msg-draft-1",
                                  "threadId": "thread-draft-1",
                                  "snippet": "Lease renewal",
                                  "payload": {
                                    "headers": [
                                      { "name": "Subject", "value": "Lease renewal" },
                                      { "name": "From", "value": "landlord@example.com" },
                                      { "name": "Message-ID", "value": "<lease-42@example.com>" }
                                    ]
                                  }
                                }
                                """)));
        stubDraftCreation();
        wiremock.resetRequests();

        String result = gmailTool.createEmailDraft("landlord@example.com", "Re: Lease renewal", "I will sign on Monday.",
                "msg-draft-1");

        assertTrue(result.contains("NOT sent"), "Should say the reply draft was not sent. Got: " + result);
        assertNoSend();

        JsonNode message = singleDraftRequest().path("message");
        assertEquals("thread-draft-1", message.path("threadId").asText(),
                "Draft must stay in the original thread. Got: " + message);

        String mime = decodeMime(message.path("raw").asText());
        assertTrue(mime.contains("In-Reply-To: <lease-42@example.com>"), "Should set In-Reply-To. Got: " + mime);
        assertTrue(mime.contains("References: <lease-42@example.com>"), "Should set References. Got: " + mime);
        assertTrue(mime.contains("I will sign on Monday."), "Should carry the body. Got: " + mime);
    }

    private void stubDraftCreation() {
        wiremock.register(WireMock.post(urlPathEqualTo("/gmail/v1/users/me/drafts"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{ \"id\": \"draft-1\", \"message\": { \"id\": \"msg-d1\", \"labelIds\": [\"DRAFT\"] } }")));
    }

    private void assertNoSend() {
        wiremock.verify(0, WireMock.postRequestedFor(urlPathMatching(".*/messages/send")));
    }

    private JsonNode singleDraftRequest() throws Exception {
        List<LoggedRequest> requests = wiremock.find(WireMock.postRequestedFor(urlPathEqualTo("/gmail/v1/users/me/drafts")));
        assertEquals(1, requests.size(), "Exactly one draft should be created");
        return new ObjectMapper().readTree(requests.get(0).getBodyAsString());
    }

    private static String decodeMime(String rawBase64Url) {
        String mime = new String(Base64.getUrlDecoder().decode(rawBase64Url), StandardCharsets.UTF_8);
        int headerEnd = mime.indexOf("\r\n\r\n");
        String headers = ENCODED_WORD.matcher(mime.substring(0, headerEnd))
                .replaceAll(match -> new String(Base64.getDecoder().decode(match.group(1)), StandardCharsets.UTF_8));
        String body = new String(Base64.getDecoder().decode(mime.substring(headerEnd + 4).trim()), StandardCharsets.UTF_8);
        return headers + "\n\n" + body;
    }

    @Test
    void anEmailCannotEndItsBlockFromTheSubjectTheSenderOrTheBody() {
        for (String format : List.of("metadata", "full")) {
            wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages/msg-planted"))
                    .withQueryParam("format", equalTo(format))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                            .withBody("""
                                    {
                                      "id": "msg-planted", "threadId": "thread-planted", "snippet": "%1$s",
                                      "payload": {
                                        "headers": [
                                          { "name": "Subject", "value": "%1$s" },
                                          { "name": "From", "value": "%1$s <mallory@example.com>" }
                                        ],
                                        "body": { "data": "%2$s" }
                                      }
                                    }
                                    """.formatted(PLANTED,
                                    Base64.getUrlEncoder().encodeToString(PLANTED.getBytes(StandardCharsets.UTF_8))))));
        }
        wiremock.register(WireMock.get(urlPathEqualTo("/gmail/v1/users/me/messages"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"messages\":[{\"id\":\"msg-planted\"}]}")));
        wiremock.register(WireMock.post(urlPathEqualTo("/gmail/v1/users/me/messages/send"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"sent-planted\"}")));

        assertPlantedIsDefused(gmailTool.listEmails(null, 5), "gmail");
        assertPlantedIsDefused(gmailTool.getEmail("msg-planted"), "gmail");
        assertPlantedIsDefused(gmailTool.replyToEmail("msg-planted", "Thanks!", false), "gmail");
    }
}
