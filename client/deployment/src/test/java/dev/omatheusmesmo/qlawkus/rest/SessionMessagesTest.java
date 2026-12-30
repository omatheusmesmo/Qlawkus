package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;

@QuarkusTest
class SessionMessagesTest {

    @Inject
    WorkingMemoryStore store;

    @Inject
    SessionStore sessionStore;

    private String newSession() {
        return given().auth().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .body("{\"title\": \"History task\"}")
                .when().post("/api/sessions")
                .then().statusCode(201)
                .extract().path("id");
    }

    private ValidatableResponse messages(String id, String query) {
        return given().auth().basic("qlawkus", "qlawkus-test")
                .when().get("/api/sessions/" + id + "/messages" + query)
                .then();
    }

    private static List<ChatMessage> conversation(int turns) {
        List<ChatMessage> all = new ArrayList<>();
        for (int i = 1; i <= turns; i++) {
            all.add(UserMessage.from("question " + i));
            all.add(AiMessage.from("answer " + i));
        }
        return all;
    }

    @Test
    void unauthenticatedReturns401() {
        given().when().get("/api/sessions/anything/messages").then().statusCode(401);
    }

    @Test
    void returnsOnlyWhatWasSaidInOrder() {
        String id = newSession();
        ToolExecutionRequest call = ToolExecutionRequest.builder().id("call-1").name("readFile").arguments("{}").build();
        store.updateMessages(id, List.of(
                SystemMessage.from("hidden persona"),
                UserMessage.from("read the file"),
                AiMessage.from(List.of(call)),
                ToolExecutionResultMessage.from(call, "file contents"),
                AiMessage.from("It says hello.")));

        messages(id, "")
                .statusCode(200)
                .body("sessionId", equalTo(id))
                .body("messages.role", contains("user", "assistant"))
                .body("messages.text", contains("read the file", "It says hello."))
                .body("before", nullValue())
                .body("compacted", equalTo(false))
                .body("truncated", equalTo(false));
    }

    @Test
    void theLastWordsOfAReplyNameTheFactsThatWereRecalledForIt() {
        String id = newSession();
        ToolExecutionRequest call = ToolExecutionRequest.builder().id("call-1").name("readFile").arguments("{}").build();
        store.updateMessages(id, List.of(
                UserMessage.from("hello"),
                AiMessage.from("Hi."),
                asked("where is my dentist?", "id-1,id-2"),
                AiMessage.from("Let me look.", List.of(call)),
                ToolExecutionResultMessage.from(call, "file contents"),
                AiMessage.from("Room 34."),
                asked("and the taxi?", "id-3")));

        messages(id, "")
                .statusCode(200)
                .body("messages.text", contains("hello", "Hi.", "where is my dentist?", "Let me look.", "Room 34.",
                        "and the taxi?"))
                .body("messages.recalledFactIds", equalTo(List.of(List.of(), List.of(), List.of(), List.of(),
                        List.of("id-1", "id-2"), List.of())));
        messages(id, "?limit=1&before=5")
                .statusCode(200)
                .body("messages[0].recalledFactIds", contains("id-1", "id-2"));
    }

    private static UserMessage asked(String text, String factIds) {
        return UserMessage.builder().addContent(TextContent.from(text))
                .attributes(Map.of(RecalledFacts.ATTRIBUTE, factIds)).build();
    }

    @Test
    void pagesBackwardsFromTheNewestWithACursor() {
        String id = newSession();
        store.updateMessages(id, conversation(3));

        messages(id, "?limit=2")
                .statusCode(200)
                .body("messages.text", contains("question 3", "answer 3"))
                .body("before", equalTo(4));
        messages(id, "?limit=2&before=4")
                .statusCode(200)
                .body("messages.text", contains("question 2", "answer 2"))
                .body("before", equalTo(2));
        messages(id, "?limit=2&before=2")
                .statusCode(200)
                .body("messages.text", contains("question 1", "answer 1"))
                .body("before", nullValue());
    }

    @Test
    void aCompactionSummaryIsNotShownAsSomethingTheOwnerSaid() {
        String id = newSession();
        String summary = "<conversation_summary>\nSummary of the earlier conversation, generated automatically.\n"
                + "The owner asked about the release.\n</conversation_summary>";
        store.updateMessages(id, List.of(
                UserMessage.from(summary),
                AiMessage.from("Continuing from there."),
                UserMessage.from(summary + "\n\nWhat is next?"),
                AiMessage.from("The smoke boot.")));

        messages(id, "")
                .statusCode(200)
                .body("compacted", equalTo(true))
                .body("messages.text", contains("Continuing from there.", "What is next?", "The smoke boot."))
                .body("messages.text", not(hasItem(containsString("conversation_summary"))));
    }

    @Test
    void aSecretInAStoredMessageIsRedacted() {
        String id = newSession();
        store.updateMessages(id, List.of(
                UserMessage.from("call it with Authorization: Bearer abcdef0123456789abcdef"),
                AiMessage.from("done")));

        messages(id, "")
                .statusCode(200)
                .body("messages[0].text", not(containsString("abcdef0123456789abcdef")));
    }

    @Test
    void saysSoWhenTheRetentionCapMayHaveDroppedOlderTurns() {
        String id = newSession();
        store.updateMessages(id, conversation(1000));

        messages(id, "?limit=1")
                .statusCode(200)
                .body("truncated", equalTo(true))
                .body("messages", hasSize(1));
    }

    @Test
    void anEmptySessionAnswersAnEmptyPage() {
        messages(newSession(), "")
                .statusCode(200)
                .body("messages", empty())
                .body("before", nullValue());
    }

    @Test
    void aLimitAboveTheCapIsClamped() {
        String id = newSession();
        store.updateMessages(id, conversation(150));

        messages(id, "?limit=100000")
                .statusCode(200)
                .body("messages", hasSize(200));
    }

    @Test
    void invalidLimitOrCursorReturns400() {
        String id = newSession();
        messages(id, "?limit=0").statusCode(400);
        messages(id, "?limit=-3").statusCode(400);
        messages(id, "?before=-1").statusCode(400);
    }

    @Test
    void unknownClosedAndInternalSessionsReturn404() {
        messages("no-such-session", "").statusCode(404);

        String id = newSession();
        given().auth().basic("qlawkus", "qlawkus-test")
                .when().post("/api/sessions/" + id + "/close").then().statusCode(204);
        messages(id, "").statusCode(404);

        Instant now = Instant.now();
        String crewId = ConversationId.CREW_PREFIX + UUID.randomUUID();
        sessionStore.save(new Session(crewId, SessionKind.CREW, SessionStatus.ACTIVE, Lifetime.EPHEMERAL, null,
                "Crew", null, null, now, now, now, null, null, List.of()));
        store.updateMessages(crewId, conversation(1));
        messages(crewId, "").statusCode(404);
    }
}
