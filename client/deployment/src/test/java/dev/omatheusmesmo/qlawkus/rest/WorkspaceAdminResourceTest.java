package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
@DisabledOnOs(OS.WINDOWS)
class WorkspaceAdminResourceTest {

    private static final String BASE = "/api/admin/workspace/repositories";

    private static final String REPOSITORY = "target/workspace-diff-repository";

    @BeforeAll
    static void repository() throws IOException, InterruptedException {
        Path directory = Files.createDirectories(Path.of(REPOSITORY));
        assertEquals(0, new ProcessBuilder("git", "init", "-q").directory(directory.toFile()).start().waitFor());
        Files.writeString(directory.resolve("note.txt"), "hello\n");
    }

    private static RequestSpecification owner() {
        return given().auth().basic("qlawkus", "qlawkus-test");
    }

    @Test
    void theOwnerListsTheRepositoriesAndReadsTheChangesOfOne() {
        owner().when().get(BASE).then().statusCode(200).body("repositories", hasItem(REPOSITORY));
        owner().queryParam("repository", REPOSITORY).when().get(BASE + "/diff").then().statusCode(200)
                .header("Cache-Control", "no-store")
                .body("files.path", hasItem("note.txt"))
                .body("files.status", hasItem("UNTRACKED"))
                .body("files[0].diff", containsString("+hello"));
    }

    @Test
    void onlyAListedRepositoryIsOpened() {
        owner().queryParam("repository", "../..").when().get(BASE + "/diff").then().statusCode(404)
                .body("error", notNullValue());
        owner().queryParam("repository", "src/../" + REPOSITORY).when().get(BASE + "/diff").then().statusCode(404);
    }

    @Test
    void aDirectoryThatIsNotARepositoryIsNotFoundAndTheNameIsRequired() {
        owner().queryParam("repository", "src").when().get(BASE + "/diff").then().statusCode(404);
        owner().when().get(BASE + "/diff").then().statusCode(400);
    }

    @Test
    void anonymousCallersAreRefused() {
        given().when().get(BASE).then().statusCode(401);
        given().queryParam("repository", REPOSITORY).when().get(BASE + "/diff").then().statusCode(401);
    }
}
