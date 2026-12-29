package dev.omatheusmesmo.qlawkus.it.markdown;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.response.ValidatableResponse;

/**
 * The limit on wrong passwords over HTTP Basic, in a distribution without the console. The setting is given by the name
 * it had up to 0.11.3, which still applies.
 */
@QuarkusTest
@TestProfile(SignInLimitTest.ThreeAttempts.class)
class SignInLimitTest {

    private static final String PASSWORD = "keystore-admin-pw";
    private static final String WRONG = "not-the-password";

    public static class ThreeAttempts extends KeystoreArgon2AuthTest.Argon2AdminAuth {
        @Override
        public Map<String, String> getConfigOverrides() {
            Map<String, String> overrides = new HashMap<>(super.getConfigOverrides());
            overrides.put("qlawkus.console.login.max-attempts", "3");
            return overrides;
        }
    }

    @Test
    void wrongPasswordsAreLimitedAndRightOnesAreNot() {
        for (int call = 0; call < 6; call++) {
            signIn(PASSWORD).statusCode(200);
        }
        signIn(WRONG).statusCode(401);
        signIn(WRONG).statusCode(401);
        signIn(PASSWORD).statusCode(200);
        signIn(WRONG).statusCode(401);

        signIn(WRONG).statusCode(429)
                .header("Retry-After", matchesPattern("[1-9]\\d*"))
                .body("error", containsString("Too many failed sign-in attempts"));
        signIn(PASSWORD).statusCode(429);
        given().when().get("/api/admin/secrets").then().statusCode(401);
    }

    private static ValidatableResponse signIn(String password) {
        return given().auth().preemptive().basic("qlawkus", password).when().get("/api/admin/secrets").then();
    }
}
