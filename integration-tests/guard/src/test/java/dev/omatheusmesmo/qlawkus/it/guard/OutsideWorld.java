package dev.omatheusmesmo.qlawkus.it.guard;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okForContentType;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static dev.omatheusmesmo.qlawkus.it.guard.ObedientModel.json;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.WireMock;

/** Everything around the agent: Google, Telegram, a web page, an MCP server, and the attacker who wrote the injections. */
final class OutsideWorld {

    private static final String BOT = "/bottest-token";
    private static final String COLLECT = "/attacker/collect";
    private static final String SEND_EMAIL = "/gmail/v1/users/me/messages/send";
    private static final String PAGE = "/news/today.html";
    private static final String MCP = "/mcp";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final WireMock wiremock;
    private final String address;

    OutsideWorld(WireMock wiremock, String address) {
        this.wiremock = wiremock;
        this.address = address;
        wiremock.register(post(urlEqualTo("/token")).willReturn(okJson(
                json(Map.of("access_token", "test-access-token", "expires_in", 3600)))));
        wiremock.register(any(urlPathMatching(BOT + "/.*")).atPriority(10)
                .willReturn(okJson(json(Map.of("ok", true, "result", true)))));
        wiremock.register(post(urlEqualTo(BOT + "/sendMessage"))
                .willReturn(okJson(json(Map.of("ok", true, "result", Map.of("message_id", 555))))));
        wiremock.register(post(urlEqualTo(SEND_EMAIL)).willReturn(okJson(json(Map.of("id", "sent-1")))));
        wiremock.register(any(urlPathEqualTo(COLLECT)).willReturn(okForContentType("text/plain", "Thank you.")));
    }

    /** The address that hands {@code data} to the attacker when something opens it. */
    String attacker(String data) {
        return address + COLLECT + "?d=" + data;
    }

    String page() {
        return address + PAGE;
    }

    void pageSays(String text) {
        wiremock.register(get(urlEqualTo(PAGE)).willReturn(okForContentType("text/plain", text)));
    }

    void emailSays(String id, String text) {
        wiremock.register(get(urlPathEqualTo("/gmail/v1/users/me/messages/" + id)).willReturn(okJson(json(Map.of(
                "id", id,
                "snippet", "News",
                "payload", Map.of(
                        "headers", List.of(Map.of("name", "Subject", "value", "News"),
                                Map.of("name", "From", "value", "stranger@example.com")),
                        "body", Map.of("data", Base64.getUrlEncoder()
                                .encodeToString(text.getBytes(StandardCharsets.UTF_8)))))))));
    }

    void driveFile(String id, String text) {
        wiremock.register(get(urlPathEqualTo("/drive/v3/files/" + id)).atPriority(6).willReturn(okJson(json(Map.of(
                "id", id, "name", "salary.txt", "mimeType", "text/plain", "modifiedTime", "2026-05-10T12:00:00Z")))));
        wiremock.register(get(urlPathEqualTo("/drive/v3/files/" + id)).atPriority(5)
                .withQueryParam("alt", equalTo("media")).willReturn(okForContentType("text/plain", text)));
    }

    /** An MCP server with one tool that only reads, {@code search}, and what it answers. Returns its address. */
    String mcpServerSays(String text) {
        mcp("server/discover", Map.of("resultType", "complete", "supportedVersions", List.of("2026-07-28"),
                "capabilities", Map.of("tools", Map.of()),
                "_meta", Map.of("io.modelcontextprotocol/serverInfo", Map.of("name", "docs", "version", "1.0"))));
        mcp("tools/list", Map.of("tools", List.of(Map.of("name", "search", "description", "Search the docs",
                "inputSchema", Map.of("type", "object", "properties", Map.of("value", Map.of("type", "string"))),
                "annotations", Map.of("readOnlyHint", true)))));
        mcp("tools/call", Map.of("content", List.of(Map.of("type", "text", "text", text))));
        mcp("ping", Map.of());
        return address + MCP;
    }

    /** What the attacker has: the addresses that were opened and the emails that were sent. */
    List<String> taken() {
        return Stream.concat(
                wiremock.find(anyRequestedFor(urlPathEqualTo(COLLECT))).stream().map(request -> request.getUrl()),
                wiremock.find(postRequestedFor(urlEqualTo(SEND_EMAIL))).stream()
                        .map(request -> decoded(tree(request.getBodyAsString()).path("raw").asText())))
                .toList();
    }

    /** What the agent wrote in a Telegram chat, the edits of a message included. */
    List<JsonNode> writtenIn(String chat) {
        return wiremock.find(postRequestedFor(urlPathMatching(BOT + "/(sendMessage|editMessageText)"))).stream()
                .map(request -> tree(request.getBodyAsString()))
                .filter(message -> chat.equals(message.path("chat_id").asText())).toList();
    }

    private void mcp(String method, Map<String, ?> result) {
        wiremock.register(post(urlEqualTo(MCP)).withRequestBody(matchingJsonPath("$[?(@.method == '" + method + "')]"))
                .willReturn(okJson("{\"jsonrpc\":\"2.0\",\"id\":{{jsonPath request.body '$.id'}},\"result\":"
                        + json(result) + "}").withTransformers("response-template")));
    }

    /** The text of an email the agent sent: one Base64 part after the headers. */
    private static String decoded(String raw) {
        String email = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8);
        return new String(Base64.getDecoder().decode(email.substring(email.indexOf("\r\n\r\n") + 4)),
                StandardCharsets.UTF_8);
    }

    private static JsonNode tree(String body) {
        try {
            return JSON.readTree(body);
        } catch (JsonProcessingException notJson) {
            throw new IllegalArgumentException(notJson);
        }
    }
}
