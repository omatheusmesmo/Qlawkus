package dev.omatheusmesmo.qlawkus.it.cognition;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;

/**
 * Exercises the skill admin REST surface over HTTP with basic auth: list, get (200/404), delete
 * (204/404), pin (200/404), lifecycle, and curate up to the restore of a merged skill. The model is mocked so the curate
 * endpoint is deterministic. This is the only test that covers the resource wiring, status codes, and the
 * {@code @Authenticated} gate.
 */
@QuarkusTest
class SkillAdminResourceTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";
    private static final String BASE = "/api/admin/skills";

    @InjectMock
    ChatModel chatModel;

    @InjectMock
    SkillSimilarity similarity;

    @Inject
    SkillStore skillStore;

    @BeforeEach
    void seed() {
        skillStore.save(new Skill("rest-skill", "a skill for the REST test", "1. step"), SkillCreator.AGENT);
    }

    @AfterEach
    void cleanup() {
        skillStore.delete("rest-skill");
        skillStore.delete("rest-again");
        skillStore.delete("rest-merged");
    }

    @Test
    void unauthenticated_isRejected() {
        given().when().get(BASE).then().statusCode(401);
    }

    @Test
    void list_returnsEverySkillWithItsState() {
        given().auth().preemptive().basic(USER, PASS)
                .when().get(BASE)
                .then().statusCode(200)
                .body("find { it.name == 'rest-skill' }.state", equalTo("ACTIVE"))
                .body("find { it.name == 'rest-skill' }.creator", equalTo("AGENT"))
                .body("find { it.name == 'rest-skill' }.createdAt", notNullValue());
    }

    @Test
    void accept_letsAProposalIntoTheIndexOnce() {
        skillStore.delete("rest-skill");
        skillStore.learn(new Skill("rest-skill", "a skill for the REST test", "1. step"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get(BASE)
                .then().body("find { it.name == 'rest-skill' }.state", equalTo("PROPOSED"));

        given().auth().preemptive().basic(USER, PASS)
                .when().post(BASE + "/rest-skill/accept")
                .then().statusCode(204);
        assertTrue(skillStore.index().stream().anyMatch(skill -> skill.name().equals("rest-skill")));

        given().auth().preemptive().basic(USER, PASS)
                .when().post(BASE + "/rest-skill/accept")
                .then().statusCode(404);
    }

    @Test
    void get_existing_and_missing() {
        given().auth().preemptive().basic(USER, PASS)
                .when().get(BASE + "/rest-skill")
                .then().statusCode(200)
                .body("description", equalTo("a skill for the REST test"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get(BASE + "/does-not-exist")
                .then().statusCode(404);
    }

    @Test
    void delete_existing_thenMissing() {
        given().auth().preemptive().basic(USER, PASS)
                .when().delete(BASE + "/rest-skill")
                .then().statusCode(204);

        given().auth().preemptive().basic(USER, PASS)
                .when().delete(BASE + "/rest-skill")
                .then().statusCode(404);
    }

    @Test
    void pin_existing_and_missing() {
        given().auth().preemptive().basic(USER, PASS)
                .when().post(BASE + "/rest-skill/pin?pinned=true")
                .then().statusCode(200)
                .body("pinned", equalTo(true));

        given().auth().preemptive().basic(USER, PASS)
                .when().post(BASE + "/does-not-exist/pin")
                .then().statusCode(404);
    }

    @Test
    void lifecycle_returnsTransitionCount() {
        given().auth().preemptive().basic(USER, PASS)
                .when().post(BASE + "/lifecycle")
                .then().statusCode(200)
                .body("$", hasKey("transitioned"))
                .body("$", hasKey("expired"));
    }

    @Test
    void curate_proposesOneSkillAndAcceptingItArchivesTheOthersUntilOneIsRestored() {
        skillStore.save(new Skill("rest-again", "the same thing", "1. the step"), SkillCreator.AGENT);
        when(similarity.pairs(any())).thenReturn(List.of(new SkillSimilarity.Pair("rest-skill", "rest-again", 0.9)));
        when(chatModel.chat(anyString()))
                .thenReturn("SAME: 2\nNAME: rest-merged\nDESCRIPTION: Both in one\n---\n1. Do the step");

        post("/curate").statusCode(200).body("proposed", equalTo(1));
        assertStates("ACTIVE", "ACTIVE", "PROPOSED");

        post("/rest-merged/accept").statusCode(204);
        assertStates("ARCHIVED", "ARCHIVED", "ACTIVE");

        post("/rest-again/archive?archived=false").statusCode(204);
        assertStates("ARCHIVED", "ACTIVE", "ACTIVE");
        post("/does-not-exist/archive").statusCode(404);
        post("/rest-again/archive").statusCode(204);
        assertStates("ARCHIVED", "ARCHIVED", "ACTIVE");
    }

    private static void assertStates(String first, String second, String merged) {
        given().auth().preemptive().basic(USER, PASS)
                .when().get(BASE)
                .then().statusCode(200)
                .body("find { it.name == 'rest-skill' }.state", equalTo(first))
                .body("find { it.name == 'rest-again' }.state", equalTo(second))
                .body("find { it.name == 'rest-merged' }.state", equalTo(merged));
    }

    private static ValidatableResponse post(String path) {
        return given().auth().preemptive().basic(USER, PASS).when().post(BASE + path).then();
    }
}
