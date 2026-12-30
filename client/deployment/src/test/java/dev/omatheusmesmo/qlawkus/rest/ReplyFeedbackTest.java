package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.TurnId;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedbacks;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;

/** The owner marks a reply as helpful or not, and the mark stays with its turn. */
@QuarkusTest
class ReplyFeedbackTest {

    private static final String HELPFUL = "{\"rating\": \"helpful\"}";

    @Inject
    WorkingMemoryStore messages;

    @Inject
    FeedbackStore store;

    @Inject
    SkillStore skills;

    private String session;
    private String turn;

    @BeforeEach
    void aSessionWithOneReply() {
        store.purgeAll();
        session = newSession();
        turn = TurnId.next();
        messages.updateMessages(session, List.of(asked("where is my dentist?", turn), AiMessage.from("Room 34.")));
    }

    @Test
    void aMarkIsStoredReadChangedAndRemoved() {
        read(session, turn).statusCode(404);

        mark(session, turn, "{\"rating\": \"not_helpful\", \"note\": \" It moved to room 35. \"}").statusCode(200)
                .body("turnId", equalTo(turn)).body("sessionId", equalTo(session))
                .body("rating", equalTo("not_helpful")).body("note", equalTo("It moved to room 35."));
        String created = read(session, turn).statusCode(200).body("rating", equalTo("not_helpful"))
                .extract().path("createdAt");

        mark(session, turn, HELPFUL).statusCode(200)
                .body("rating", equalTo("helpful")).body("note", nullValue()).body("createdAt", equalTo(created));
        remove(session, turn).statusCode(204);
        read(session, turn).statusCode(404);
        remove(session, turn).statusCode(204);
    }

    @Test
    void theMarkSaysWhichFactsAndSkillsTheReplyHad() {
        ToolExecutionRequest view = ToolExecutionRequest.builder().id("call-1").name("viewSkill")
                .arguments("{\"name\": \"find-the-room\"}").build();
        skills.save(new Skill("find-the-room", "Finds a room", "Look at the door."));
        try {
            messages.updateMessages(session, List.of(asked("where is my dentist?", turn), AiMessage.from(view),
                    ToolExecutionResultMessage.from(view, "Look at the door."), AiMessage.from("Room 34."),
                    asked("and the taxi?", TurnId.next()), AiMessage.from("At nine.")));

            mark(session, turn, HELPFUL).statusCode(200)
                    .body("recalledFactIds", contains("id-1", "id-2")).body("skills", contains("find-the-room"));
        } finally {
            skills.delete("find-the-room");
        }
    }

    @Test
    void theMessagesOfTheSessionCarryTheTurnAndItsMark() {
        String second = TurnId.next();
        messages.updateMessages(session, List.of(UserMessage.from("an old question"), AiMessage.from("An old answer."),
                asked("where is my dentist?", turn), AiMessage.from("Let me look."), AiMessage.from("Room 34."),
                asked("and the taxi?", second), AiMessage.from("At nine.")));
        mark(session, turn, HELPFUL).statusCode(200);

        owner().get("/api/sessions/" + session + "/messages").then().statusCode(200)
                .body("messages.turnId", contains(nullValue(), nullValue(), nullValue(), nullValue(), equalTo(turn),
                        nullValue(), equalTo(second)))
                .body("messages[4].feedback.rating", equalTo("helpful"))
                .body("messages[6].feedback", nullValue());
    }

    @Test
    void aMarkOutlivesTheMessagesOfItsTurnAndTheSession() {
        mark(session, turn, HELPFUL).statusCode(200);
        messages.updateMessages(session, List.of(UserMessage.from("<conversation_summary>x</conversation_summary>")));

        read(session, turn).statusCode(200);
        owner().post("/api/sessions/" + session + "/close").then().statusCode(204);
        mark(session, turn, "{\"rating\": \"not_helpful\"}").statusCode(200)
                .body("recalledFactIds", contains("id-1", "id-2"));
        remove(session, turn).statusCode(204);
        mark(session, turn, HELPFUL).statusCode(404);
    }

    @Test
    void onlyAReplyThatIsStoredInThatSessionCanBeMarked() {
        String unanswered = TurnId.next();
        messages.updateMessages(session, List.of(asked("where is my dentist?", turn), AiMessage.from("Room 34."),
                asked("and the taxi?", unanswered)));

        mark(session, TurnId.next(), HELPFUL).statusCode(404).body("error", containsString("no stored reply"));
        mark(session, unanswered, HELPFUL).statusCode(404);
        mark(session, "../" + turn, HELPFUL).statusCode(404);
        mark(newSession(), turn, HELPFUL).statusCode(404);
        mark("task-unknown", turn, HELPFUL).statusCode(404);
        mark(session, turn, HELPFUL).statusCode(200);
        read(newSession(), turn).statusCode(404);
        remove(newSession(), turn).statusCode(204);
        read(session, turn).statusCode(200);
    }

    @Test
    void aRatingOrANoteThatDoesNotFitIsRefused() {
        mark(session, turn, "{\"rating\": \"great\"}").statusCode(400).body("error", containsString("helpful"));
        mark(session, turn, "{}").statusCode(400);
        mark(session, turn, "").statusCode(400);
        mark(session, turn, "{\"rating\": \"helpful\", \"note\": \"" + "x".repeat(ReplyFeedbacks.MAX_NOTE + 1) + "\"}")
                .statusCode(400);
        read(session, turn).statusCode(404);
    }

    @Test
    void aSecretInTheNoteIsNotStored() {
        String secret = "ghp_" + "a".repeat(36);

        mark(session, turn, "{\"rating\": \"not_helpful\", \"note\": \"it used " + secret + "\\u0007\"}").statusCode(200)
                .body("note", equalTo("it used [redacted]"));

        read(session, turn).body("note", not(containsString(secret)));
    }

    @Test
    void theOwnerListsTheMarksOfEverySession() {
        String other = newSession();
        String otherTurn = TurnId.next();
        messages.updateMessages(other, List.of(asked("and the taxi?", otherTurn), AiMessage.from("At nine.")));
        mark(session, turn, HELPFUL).statusCode(200);
        mark(other, otherTurn, "{\"rating\": \"not_helpful\"}").statusCode(200);

        listed("").statusCode(200).body("size()", equalTo(2));
        listed("?rating=not_helpful").statusCode(200).body("turnId", contains(otherTurn));
        listed("?since=" + Instant.now().plusSeconds(60)).statusCode(200).body("$", empty());
        listed("?limit=1").statusCode(200).body("size()", equalTo(1));
        listed("?rating=great").statusCode(400);
        listed("?since=yesterday").statusCode(400);
        listed("?limit=0").statusCode(400);
    }

    @Test
    void purgingAllMemoryForgetsTheMarks() {
        mark(session, turn, HELPFUL).statusCode(200);

        owner().delete("/api/admin/memory?all=true").then().statusCode(204);

        read(session, turn).statusCode(404);
    }

    @Test
    void nobodyElseReadsOrMarks() {
        String path = path(session, turn);
        given().contentType(ContentType.JSON).body(HELPFUL).put(path).then().statusCode(401);
        given().get(path).then().statusCode(401);
        given().delete(path).then().statusCode(401);
        given().get("/api/admin/feedback").then().statusCode(401);
    }

    private static UserMessage asked(String text, String turn) {
        return UserMessage.builder().addContent(TextContent.from(text))
                .attributes(Map.of(TurnId.ATTRIBUTE, turn, RecalledFacts.ATTRIBUTE, "id-1,id-2")).build();
    }

    private static String newSession() {
        return owner().body("{\"title\": \"Marked task\"}").post("/api/sessions").then().statusCode(201).extract().path("id");
    }

    private static ValidatableResponse mark(String session, String turn, String body) {
        return owner().body(body).put(path(session, turn)).then();
    }

    private static ValidatableResponse read(String session, String turn) {
        return owner().get(path(session, turn)).then();
    }

    private static ValidatableResponse remove(String session, String turn) {
        return owner().delete(path(session, turn)).then();
    }

    private static ValidatableResponse listed(String query) {
        return owner().get("/api/admin/feedback" + query).then();
    }

    private static String path(String session, String turn) {
        return "/api/sessions/" + session + "/turns/" + turn + "/feedback";
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON);
    }
}
