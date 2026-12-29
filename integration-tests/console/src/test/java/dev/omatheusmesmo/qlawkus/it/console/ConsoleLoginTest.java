package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.Cookie;
import io.restassured.response.Response;

/**
 * End-to-end coverage of console form login, session cookies, logout revocation, path separation,
 * and failed-login rate limiting + safe logging.
 */
@QuarkusTest
@TestProfile(ConsoleLoginTest.LoginProfile.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ConsoleLoginTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";
    private static final String COOKIE_NAME = "quarkus-credential";

    public static class LoginProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.sign-in.max-attempts", "3",
                    "qlawkus.sign-in.window", "PT5M");
        }
    }

    @Test
    @Order(1)
    void unauthenticatedConsoleRedirectsToLoginAndReturnsToOriginalPageAfterLogin() {
        Response unauth = given().redirects().follow(false)
                .when().get("/console/memory");
        unauth.then().statusCode(302)
                .header("Location", endsWith("/console/login"));

        String locationCookie = unauth.cookie("quarkus-redirect-location");
        assertNotNull(locationCookie, "redirect location cookie should be set");

        Response loginPage = given().when().get("/console/login");
        loginPage.then().statusCode(200)
                .body(containsString("Qlawkus"))
                .body(containsString("name=\"username\""))
                .body(containsString("name=\"password\""))
                .body(containsString("/console/app.css"))
                .body(containsString("href=\"/console/favicon.svg\""))
                .body(containsString("/console/theme.js"))
                .body(not(containsString("<script>")));

        Response loginPost = given().redirects().follow(false)
                .cookie("quarkus-redirect-location", locationCookie)
                .contentType("application/x-www-form-urlencoded")
                .formParam("username", USER)
                .formParam("password", PASS)
                .when().post("/console/login");
        loginPost.then().statusCode(302)
                .header("Location", endsWith("/console/memory"));

        Cookie sessionCookie = loginPost.detailedCookie(COOKIE_NAME);
        assertNotNull(sessionCookie, "session cookie must be set after valid login");
        assertTrue(sessionCookie.isHttpOnly(), "session cookie must be HttpOnly");
        String setCookieHeader = loginPost.headers().getValues("Set-Cookie").stream()
                .filter(h -> h.startsWith(COOKIE_NAME + "="))
                .findFirst()
                .orElse("");
        assertTrue(setCookieHeader.toLowerCase(Locale.ROOT).contains("httponly"),
                "Set-Cookie must include HttpOnly: " + setCookieHeader);
        assertTrue(setCookieHeader.contains("SameSite=Strict"),
                "Set-Cookie must include SameSite=Strict: " + setCookieHeader);

        given().redirects().follow(false)
                .cookie(COOKIE_NAME, sessionCookie.getValue())
                .when().get("/console/memory")
                .then().statusCode(200)
                .body(containsString("href=\"/console/favicon.svg\""))
                .body(containsString(USER))
                .body(containsString("action=\"/console/logout\""))
                .body(containsString("Sign out"));
    }

    @Test
    @Order(2)
    void consoleRefusesBasicCredentialsWhileApiStillAcceptsBasicAndRejectsUnauthWith401() {
        given().redirects().follow(false)
                .auth().preemptive().basic(USER, PASS)
                .when().get("/console")
                .then().statusCode(302)
                .header("Location", endsWith("/console/login"));

        given().redirects().follow(false)
                .when().get("/api/admin/memory")
                .then().statusCode(401);

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/memory")
                .then().statusCode(200);
    }

    @Test
    @Order(3)
    void logoutRevokesCookieSoReplayingOldCookieIsRefused() {
        Response login = given().redirects().follow(false)
                .contentType("application/x-www-form-urlencoded")
                .formParam("username", USER)
                .formParam("password", PASS)
                .when().post("/console/login");
        login.then().statusCode(302);
        String oldCookie = login.cookie(COOKIE_NAME);
        assertNotNull(oldCookie);

        given().cookie(COOKIE_NAME, oldCookie)
                .when().get("/console")
                .then().statusCode(200);

        given().cookie(COOKIE_NAME, oldCookie)
                .when().get("/api/admin/memory")
                .then().statusCode(200);

        Response logout = given().redirects().follow(false)
                .cookie(COOKIE_NAME, oldCookie)
                .when().post("/console/logout");
        logout.then().statusCode(303)
                .header("Location", endsWith("/console/login"));

        given().redirects().follow(false)
                .cookie(COOKIE_NAME, oldCookie)
                .when().get("/console")
                .then().statusCode(302)
                .header("Location", endsWith("/console/login"));

        given().redirects().follow(false)
                .cookie(COOKIE_NAME, oldCookie)
                .when().get("/console/memory")
                .then().statusCode(302)
                .header("Location", endsWith("/console/login"));

        given().redirects().follow(false)
                .cookie(COOKIE_NAME, oldCookie)
                .when().get("/api/admin/memory")
                .then().statusCode(401);

        given().redirects().follow(false)
                .cookie(COOKIE_NAME, oldCookie)
                .when().get("/console/login")
                .then().statusCode(200);
    }

    @Test
    @Order(4)
    void wrongPasswordShowsGenericErrorLogsSafelyAndHitsRateLimit() {
        List<LogRecord> records = new CopyOnWriteArrayList<>();
        Logger root = Logger.getLogger("");
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        root.addHandler(capture);
        try {
            String wrongPass = "wrong-secret-attempt-999";
            for (int attempt = 0; attempt < 3; attempt++) {
                Response failed = given().redirects().follow(false)
                        .contentType("application/x-www-form-urlencoded")
                        .formParam("username", USER)
                        .formParam("password", wrongPass)
                        .when().post("/console/login");
                failed.then().statusCode(302)
                        .header("Location", endsWith("/console/login?error=1"));
                assertFalse(failed.cookies().containsKey(COOKIE_NAME),
                        "failed login must not issue a session cookie");

                given().when().get("/console/login?error=1")
                        .then().statusCode(200)
                        .body(containsString("Sign in failed"))
                        .body(not(containsString("invalid password")))
                        .body(not(containsString("unknown user")));
            }

            List<String> failedMessages = records.stream()
                    .map(LogRecord::getMessage)
                    .filter(msg -> msg != null && msg.contains("Console login failed"))
                    .toList();
            assertFalse(failedMessages.isEmpty(), "failed login must log 'Console login failed'");
            for (String msg : failedMessages) {
                assertFalse(msg.contains(USER), "log must not contain username: " + msg);
                assertFalse(msg.contains(wrongPass), "log must not contain password: " + msg);
            }

            Response rateLimited = given().redirects().follow(false)
                    .contentType("application/x-www-form-urlencoded")
                    .formParam("username", USER)
                    .formParam("password", PASS)
                    .when().post("/console/login");
            rateLimited.then().statusCode(429)
                    .body(containsString("Too many failed sign-in attempts"));
            assertFalse(rateLimited.cookies().containsKey(COOKIE_NAME),
                    "rate-limited login must not issue a session cookie");

            given().auth().preemptive().basic(USER, PASS)
                    .when().get("/api/admin/diagnostics")
                    .then().statusCode(429);
        } finally {
            root.removeHandler(capture);
        }
    }
}
