package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;

@QuarkusTest
@ConnectWireMock
class TranscriptAdminResourceTest {

    private static final String SECRET = "shell-secret-value-0123456789";

    WireMock wiremock;

    @Inject
    FactStore facts;

    @BeforeEach
    void startWithoutConversations() {
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        facts.purgeBySource("transcript");
    }

    @AfterEach
    void leaveNothingBehind() {
        facts.purgeBySource("transcript");
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "/export?from=2026-03-01&to=2026-03-02" })
    void onlyTheOwnerReadsThem(String path) {
        given().when().get("/api/admin/memory/transcripts" + path).then().statusCode(401);
    }

    @Test
    void anOldAnswerIsFoundByAWordInIt() {
        said("USER: Which paint did we use?", "2026-03-01T10:00:00.000001Z", "qlawkus-shared", null);
        said("AI: The living room is Example Blue.", "2026-03-01T10:00:00.000002Z", "qlawkus-shared", "external");
        said("USER: Thanks", "2026-03-02T10:00:00.000001Z", "task-1", null);

        search(Map.of("q", "blue"))
                .statusCode(200)
                .header("Cache-Control", containsString("no-store"))
                .body("hits.id", contains(FactChunker.factId("AI: The living room is Example Blue.")))
                .body("hits[0].sessionId", equalTo("qlawkus-shared"))
                .body("hits[0].role", equalTo("assistant"))
                .body("hits[0].at", equalTo("2026-03-01T10:00:00.000002Z"))
                .body("hits[0].origin", equalTo("external"))
                .body("hits[0].text", equalTo("The living room is Example Blue."))
                .body("nextCursor", nullValue());
        search(Map.of()).body("hits.text",
                contains("Thanks", "The living room is Example Blue.", "Which paint did we use?"));
        search(Map.of("role", "user", "session", "qlawkus-shared")).body("hits.text", contains("Which paint did we use?"));
        search(Map.of("q", "green")).body("hits", empty());
    }

    @Test
    void theNextPageStartsWhereThisOneEnded() {
        for (int i = 1; i <= 5; i++) {
            said("USER: Note " + i, "2026-03-01T10:00:0" + i + "Z", "qlawkus-shared", null);
        }

        String second = search(Map.of("q", "note", "limit", 2)).body("hits.text", contains("Note 5", "Note 4"))
                .extract().path("nextCursor");
        said("USER: Note 6", "2026-03-01T10:00:06Z", "qlawkus-shared", null);
        String third = search(Map.of("q", "note", "limit", 2, "cursor", second))
                .body("hits.text", contains("Note 3", "Note 2")).extract().path("nextCursor");
        search(Map.of("q", "note", "limit", 2, "cursor", third))
                .body("hits.text", contains("Note 1")).body("nextCursor", nullValue());
        search(Map.of("q", "note", "limit", 6)).body("nextCursor", nullValue());
    }

    @Test
    void aDayIsADayInTheZoneOfTheOwner() {
        said("USER: Late", "2026-03-02T01:30:00.000001Z", "qlawkus-shared", null);

        search(Map.of("from", "2026-03-01", "to", "2026-03-01")).body("hits.text", contains("Late"));
        search(Map.of("from", "2026-03-02")).body("hits", empty());
        search(Map.of("from", "2026-03-02", "zone", "UTC")).body("hits.text", contains("Late"));
        search(Map.of("to", "2026-03-01", "zone", "UTC")).body("hits", empty());
    }

    @Test
    void whatTheOwnerDidNotSayOrHearIsLeftOut() {
        said("AI: Looked at the checklist", "2026-03-01T10:00:01Z", ConversationId.HEARTBEAT, null);
        said("AI: Worked on a part", "2026-03-01T10:00:02Z", ConversationId.crew("0123456789abcdef", "reader"), null);
        said("AI: Thought at the start", "2026-03-01T10:00:03Z", ConversationId.SYSTEM, null);
        said("AI:", "2026-03-01T10:00:04Z", "qlawkus-shared", null);
        said("USER: <conversation_summary>Summary of a boat</conversation_summary>", "2026-03-01T10:00:05Z",
                "qlawkus-shared", null);
        said("USER: <conversation_summary>Summary of a boat</conversation_summary>\nGo on", "2026-03-01T10:00:06Z",
                "qlawkus-shared", null);

        search(Map.of()).body("hits.text", contains("Go on"));
        search(Map.of("q", "boat")).body("hits", empty());
    }

    @Test
    void aSecretIsMaskedAndIsNotFoundByItsValue() {
        said("USER: The value is " + SECRET + " for now", "2026-03-01T10:00:00Z", "qlawkus-shared", null);

        search(Map.of("q", "value for now")).body("hits.text", contains("The value is [redacted] for now"));
        search(Map.of("q", SECRET)).body("hits", empty());
        assertFalse(export("2026-03-01", "2026-03-01").contains(SECRET));
    }

    @Test
    void theExportHoldsTheDaysOldestFirstAndNothingSaidChangesTheDocument() {
        said("USER: Before", "2026-02-28T10:00:00Z", "qlawkus-shared", null);
        said("AI: See\n# Not a heading\n````\ncode\n````", "2026-03-01T13:05:00.000002Z", "qlawkus-shared", "external");
        said("USER: What does it say?", "2026-03-01T13:05:00.000001Z", "qlawkus-shared", null);
        said("USER: Next day", "2026-03-02T13:05:00Z", "task-1", null);

        String document = export("2026-03-01", "2026-03-02");

        assertEquals("""
                ## 2026-03-01

                ### 10:05 Owner in `qlawkus-shared`

                ```text
                What does it say?
                ```

                ### 10:05 Agent in `qlawkus-shared` (from outside content)

                `````text
                See
                # Not a heading
                ````
                code
                ````
                `````

                ## 2026-03-02

                ### 10:05 Owner in `task-1`

                ```text
                Next day
                ```
                """, document.substring(document.indexOf("## 2026")));
        assertTrue(document.startsWith("# Conversations from 2026-03-01 to 2026-03-02\n\nTimes are in America/Sao_Paulo."),
                document);
    }

    @Test
    void anExportOfDaysWithoutConversationsSaysSo() {
        assertTrue(export("2026-01-01", "2026-01-01").endsWith("\nThere is no message in these days.\n"));
    }

    @ParameterizedTest(name = "{0}={1}")
    @CsvSource(quoteCharacter = '\'', value = {
            "q, !!, The search text needs a letter or a digit",
            "from, yesterday, from must be a day such as 2026-12-31",
            "to, 2026-02-30, to must be a day such as 2026-12-31",
            "zone, Nowhere, zone must be a time zone such as America/Sao_Paulo",
            "role, system, role must be user or assistant",
            "limit, 0, limit must be between 1 and 200",
            "limit, 201, limit must be between 1 and 200",
            "cursor, '***', cursor must be the nextCursor of an earlier answer",
            "cursor, YWJj, cursor must be the nextCursor of an earlier answer",
    })
    void aRequestThatCannotBeReadSaysWhy(String name, String value, String error) {
        search(Map.of(name, value)).statusCode(400).body("error", equalTo(error));
    }

    @Test
    void aSearchThatIsTooLongIsRefused() {
        search(Map.of("q", "a".repeat(200))).statusCode(200);
        search(Map.of("q", "a".repeat(201))).statusCode(400);
    }

    @ParameterizedTest(name = "{0} to {1}: {2}")
    @CsvSource({ ",2026-03-01,400", "2026-03-01,,400", "2026-03-02,2026-03-01,400", "2026-01-01,2027-01-01,200",
            "2026-01-01,2027-01-02,400" })
    void anExportHasAClosedRangeOfAtMostAYear(String from, String to, int status) {
        Map<String, String> range = new HashMap<>();
        range.put("from", from == null ? "" : from);
        range.put("to", to == null ? "" : to);
        given().auth().basic("qlawkus", "qlawkus-test").queryParams(range)
                .get("/api/admin/memory/transcripts/export").then().statusCode(status);
    }

    private String export(String from, String to) {
        return given().auth().basic("qlawkus", "qlawkus-test").queryParams(Map.of("from", from, "to", to))
                .get("/api/admin/memory/transcripts/export").then().statusCode(200)
                .header("Content-Type", containsString("text/markdown"))
                .header("Content-Disposition",
                        equalTo("attachment; filename=\"conversations-" + from + "-to-" + to + ".md\""))
                .header("Cache-Control", containsString("no-store")).extract().asString();
    }

    private ValidatableResponse search(Map<String, ?> query) {
        return given().auth().basic("qlawkus", "qlawkus-test").queryParams(query).get("/api/admin/memory/transcripts").then();
    }

    private void said(String text, String at, String session, String origin) {
        Map<String, Object> metadata = new HashMap<>(
                Map.of("source", "transcript", "memoryId", session, FactStore.STORED_AT, at));
        if (origin != null) {
            metadata.put("origin", origin);
        }
        facts.store(text, metadata);
        assertEquals(List.of(FactChunker.factId(text)), facts.get(FactChunker.factId(text)).stream().map(f -> f.id()).toList());
    }
}
