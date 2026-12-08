package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.endsWith;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.restassured.RestAssured;
import io.restassured.specification.RequestSpecification;

/**
 * Form-login session helper for console integration tests. Caches one session cookie per running
 * Quarkus server port and user while leaving {@code /api/*} tests on HTTP Basic.
 */
final class ConsoleAuth {

    private static final String COOKIE_NAME = "quarkus-credential";
    private static final Map<String, String> SESSIONS = new ConcurrentHashMap<>();

    private ConsoleAuth() {
    }

    static RequestSpecification session() {
        return session("qlawkus", "qlawkus-test");
    }

    static RequestSpecification session(String user, String password) {
        String key = RestAssured.baseURI + ":" + RestAssured.port + ":" + user;
        String cookie = SESSIONS.computeIfAbsent(key, ignored -> login(user, password));
        return given().cookie(COOKIE_NAME, cookie);
    }

    static String login(String user, String password) {
        return given().redirects().follow(false)
                .contentType("application/x-www-form-urlencoded")
                .formParam("username", user)
                .formParam("password", password)
                .when().post("/console/login")
                .then().statusCode(302)
                .extract().cookie(COOKIE_NAME);
    }

    static void assertRequiresLogin(String path) {
        given().redirects().follow(false)
                .when().get(path)
                .then().statusCode(302)
                .header("Location", endsWith("/console/login"));
    }

    static void assertPostRequiresLogin(String path) {
        given().redirects().follow(false)
                .when().post(path)
                .then().statusCode(302)
                .header("Location", endsWith("/console/login"));
    }
}
