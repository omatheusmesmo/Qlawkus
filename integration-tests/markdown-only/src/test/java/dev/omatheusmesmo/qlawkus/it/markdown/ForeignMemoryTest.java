package dev.omatheusmesmo.qlawkus.it.markdown;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import tools.jackson.databind.json.JsonMapper;

/** The owner looks at what another agent remembered and takes some of it. */
@QuarkusTest
class ForeignMemoryTest {

    private static final String IMPORT = "/api/admin/import/foreign";
    private static final String FACTS = "/api/admin/memory/facts";
    private static final String SKILLS = "/api/admin/skills";
    private static final String TOKEN = "ghp_" + "a1B2".repeat(9);

    @Test
    void whatTheOwnerPicksIsRememberedAndNothingElse() throws IOException {
        byte[] archive = zip("agent/MEMORY.md", "## Food\n\n- Likes tea &amp; cake\n- Likes rain\n- Key " + TOKEN + "\n",
                "agent/settings.json", "{\"permissions\":{\"allow\":[\"Bash\"]}}");

        Response shown = preview(archive);
        JsonPath preview = shown.then().statusCode(200)
                .body("items.text", equalTo(List.of("Food: Likes tea &amp; cake", "Food: Likes rain")))
                .body("refused.entry", equalTo(List.of("agent/MEMORY.md line 5")))
                .body("leftOut.entry", equalTo(List.of("agent/settings.json"))).extract().jsonPath();
        assertFalse(shown.asString().contains(TOKEN));
        assertEquals(0, stored("Likes").getInt("total"), "a preview writes nothing");

        String picked = JsonMapper.shared()
                .writeValueAsString(
                        Map.of("digest", preview.getString("digest"), "ids", List.of(preview.getString("items[1].id"))));
        load(archive, picked).then().statusCode(200).body("imported", equalTo(1)).body("complete", equalTo(true));

        JsonPath facts = stored("Likes");
        assertEquals(List.of("Food: Likes rain"), facts.getList("facts.text"));
        assertEquals(List.of("external"), facts.getList("facts.origin"));
        preview(archive).then().statusCode(200).body("items.known", hasItems(false, true));
        load(archive, picked).then().statusCode(200).body("imported", equalTo(0)).body("unchanged", equalTo(1));
        load(zip("MEMORY.md", "- Likes snow"), picked).then().statusCode(400).body("error", containsString("not the one"));

        owner().delete(FACTS + "/" + facts.getString("facts[0].id")).then().statusCode(204);
    }

    @Test
    void aSkillThatIsPickedIsNotInUseBeforeTheOwnerAcceptsIt() throws IOException {
        byte[] archive = zip("agent/skills/foreign-digest/SKILL.md",
                "---\nname: foreign-digest\ndescription: An example\n---\n\n1. Run the script\n",
                "agent/skills/foreign-digest/scripts/run.sh", "echo 1");
        JsonPath preview = preview(archive).then().statusCode(200)
                .body("skills.name", equalTo(List.of("foreign-digest")))
                .body("skills[0].scripts", equalTo(List.of("run.sh"))).extract().jsonPath();

        load(archive, JsonMapper.shared().writeValueAsString(
                Map.of("digest", preview.getString("digest"), "ids", List.of(preview.getString("skills[0].id")))))
                .then().statusCode(200).body("proposed", equalTo(List.of("foreign-digest")));

        String state = "find { it.name == 'foreign-digest' }.state";
        owner().get(SKILLS).then().statusCode(200).body(state, equalTo("PROPOSED"));
        owner().post(SKILLS + "/foreign-digest/accept").then().statusCode(204);
        owner().get(SKILLS).then().statusCode(200).body(state, equalTo("ACTIVE"));
        owner().delete(SKILLS + "/foreign-digest").then().statusCode(204);
    }

    @Test
    void thePersonaIsShownAndNotTakenUnlessItIsPicked() throws IOException {
        JsonPath preview = preview(zip("agent/SOUL.md", "You are a patient cat.", "agent/MEMORY.md", "- Likes snow"))
                .then().statusCode(200).extract().jsonPath();

        assertEquals("You are a patient cat.", preview.getString("persona.text"));
        assertFalse(preview.getBoolean("persona.known"));
    }

    @Test
    void onlyTheOwnerImportsAndBothFilesAreNeeded() throws IOException {
        byte[] archive = zip("MEMORY.md", "- Likes tea");
        given().contentType("application/zip").body(archive).post(IMPORT + "/preview").then().statusCode(401);
        given().multiPart("archive", "a.zip", archive).post(IMPORT).then().statusCode(401);
        owner().multiPart("archive", "a.zip", archive).post(IMPORT).then().statusCode(400);
        load(archive, "{}").then().statusCode(400).body("error", containsString("digest"));
    }

    private static Response preview(byte[] archive) {
        return owner().contentType("application/zip").body(archive).post(IMPORT + "/preview");
    }

    private static Response load(byte[] archive, String selection) {
        return owner().multiPart("archive", "agent.zip", archive, "application/zip")
                .multiPart("selection", "picked.json", selection.getBytes(StandardCharsets.UTF_8), "application/json")
                .post(IMPORT);
    }

    private static JsonPath stored(String text) {
        return owner().queryParam("text", text).queryParam("source", "import").get(FACTS).then().statusCode(200).extract()
                .jsonPath();
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    private static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (int i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry(entries[i]));
                zip.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
            }
        }
        return bytes.toByteArray();
    }
}
