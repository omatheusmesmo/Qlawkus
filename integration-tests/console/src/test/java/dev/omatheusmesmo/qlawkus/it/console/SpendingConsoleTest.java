package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/** The owner sees what the models cost on the Overview and sets the limits there. */
@QuarkusTest
class SpendingConsoleTest {

    private static final String LIMITS = "/api/admin/usage/limits";

    @AfterEach
    void removeTheLimits() {
        ConsoleAuth.session().delete(LIMITS).then().statusCode(200);
    }

    @Test
    void theOwnerSetsALimitWithTheFormAndRemovesItAgain() {
        assertThat(overview(), containsString("hx-put=\"" + LIMITS + "\""));
        assertThat(overview(), not(containsString(" of 12.50 (")));

        save("12.50", "");
        assertThat(overview(), containsString(" of 12.50 ("));
        assertThat(overview(), containsString("value=\"12.50\""));

        save("", "");
        assertThat(overview(), not(containsString(" of 12.50 (")));
    }

    private static void save(String perDay, String perMonth) {
        ConsoleAuth.session().formParam("perDay", perDay).formParam("perMonth", perMonth).put(LIMITS)
                .then().statusCode(200);
    }

    private static String overview() {
        return ConsoleAuth.session().get("/console").then().statusCode(200).extract().asString();
    }
}
