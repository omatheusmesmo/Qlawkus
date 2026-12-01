package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

@QuarkusTest
class McpConsoleAbsentTest {
    @Test
    void consoleWithoutMcpDoesNotAdvertiseOrServeItsPage() {
        ConsoleAuth.session().get("/console")
                .then().statusCode(200).body(not(containsString("href=\"/console/mcp\"")));
        ConsoleAuth.session().get("/console/mcp")
                .then().statusCode(404);
    }
}
