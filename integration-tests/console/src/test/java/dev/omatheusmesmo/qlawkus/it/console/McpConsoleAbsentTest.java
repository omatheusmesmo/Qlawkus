package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.*;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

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
