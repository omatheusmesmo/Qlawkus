package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@ConnectWireMock
@TestProfile(TelegramToolProgressProfile.class)
class TelegramFileDeliveryTest {

    private static final String SEND_DOCUMENT = "/bottest-token/sendDocument";
    private static final String REPORT = "item,count\nbooks,2\n";

    WireMock wiremock;

    @Inject
    TelegramProviderAdapter adapter;

    @BeforeEach
    void resetWiremock() {
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
    }

    @Test
    void sendsAMultipartDocumentToTheOriginalChat() {
        wiremock.register(post(urlEqualTo(SEND_DOCUMENT))
                .willReturn(okJson("{\"ok\":true,\"result\":{\"message_id\":7}}")));

        adapter.sendFile("123", "report.csv", "text/csv", REPORT.getBytes(StandardCharsets.UTF_8))
                .await().atMost(Duration.ofSeconds(5));

        wiremock.verifyThat(postRequestedFor(urlEqualTo(SEND_DOCUMENT))
                .withRequestBody(containing("name=\"chat_id\""))
                .withRequestBody(containing("\r\n\r\n123\r\n"))
                .withRequestBody(containing("name=\"document\"; filename=\"report.csv\""))
                .withRequestBody(containing(REPORT)));
    }

    @Test
    void aTopicDocumentIncludesBothChatAndThreadIds() {
        wiremock.register(post(urlEqualTo(SEND_DOCUMENT))
                .willReturn(okJson("{\"ok\":true,\"result\":{\"message_id\":7}}")));

        adapter.sendFile("123", Optional.of("42"), "report.csv", "text/csv",
                REPORT.getBytes(StandardCharsets.UTF_8)).await().atMost(Duration.ofSeconds(5));

        wiremock.verifyThat(1, postRequestedFor(urlEqualTo(SEND_DOCUMENT))
                .withRequestBody(containing("name=\"chat_id\""))
                .withRequestBody(containing("\r\n\r\n123\r\n"))
                .withRequestBody(containing("name=\"message_thread_id\""))
                .withRequestBody(containing("\r\n\r\n42\r\n")));
    }

    @Test
    void failsIfTelegramDoesNotAcknowledgeTheDocument() {
        wiremock.register(post(urlEqualTo(SEND_DOCUMENT)).willReturn(okJson("{\"ok\":false}")));

        assertThrows(IllegalStateException.class, () -> adapter
                .sendFile("123", "report.csv", "text/csv", REPORT.getBytes(StandardCharsets.UTF_8))
                .await().atMost(Duration.ofSeconds(5)));
        wiremock.verifyThat(1, postRequestedFor(urlEqualTo(SEND_DOCUMENT)));
    }

    @Test
    void sendsBinaryPdfBytesWithoutTextMangling() {
        wiremock.register(post(urlEqualTo(SEND_DOCUMENT))
                .willReturn(okJson("{\"ok\":true,\"result\":{\"message_id\":8}}")));
        byte[] pdfBytes = new byte[] { '%', 'P', 'D', 'F', '-', '1', '.', '4', '\n', '%',
                (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, '\n', '%', '%', 'E', 'O', 'F', '\n' };

        adapter.sendFile("123", "report.pdf", "application/pdf", pdfBytes)
                .await().atMost(Duration.ofSeconds(5));

        wiremock.verifyThat(postRequestedFor(urlEqualTo(SEND_DOCUMENT))
                .withRequestBody(containing("name=\"document\"; filename=\"report.pdf\""))
                .withRequestBody(matching("(?is).*content-type:\\s*application/pdf.*")));
        byte[] body = wiremock.find(postRequestedFor(urlEqualTo(SEND_DOCUMENT))).getFirst().getBody();
        assertTrue(containsBytes(body, pdfBytes));
    }

    private static boolean containsBytes(byte[] haystack, byte[] needle) {
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            if (Arrays.equals(haystack, i, i + needle.length, needle, 0, needle.length)) {
                return true;
            }
        }
        return false;
    }
}
