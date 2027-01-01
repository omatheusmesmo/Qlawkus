package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.usage.UsageKey;
import dev.omatheusmesmo.qlawkus.usage.UsageLog;
import dev.omatheusmesmo.qlawkus.usage.UsageOrigin;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;
import dev.omatheusmesmo.qlawkus.usage.UsageTotals;
import io.quarkus.test.junit.QuarkusTest;

/** The owner reads what the model calls of a month used and cost. */
@QuarkusTest
class UsageConsoleTest {

    private static final String LIMITS = "/api/admin/usage/limits";

    @Inject
    UsageLog log;

    @Inject
    UsageRecorder usage;

    @AfterEach
    void removeTheLimits() {
        ConsoleAuth.session().delete(LIMITS).then().statusCode(200);
    }

    @Test
    void requiresAuthentication() {
        given().redirects().follow(false).when().get("/console/usage")
                .then().statusCode(302).header("Location", endsWith("/console/login"));
    }

    @Test
    void showsTheLinesOfThisMonthWithTheLimitNextToTheCost() {
        LocalDate today = usage.today();
        add(today, UsageOrigin.CREW);
        ConsoleAuth.session().formParam("perDay", "").formParam("perMonth", "98765").put(LIMITS).then().statusCode(200);

        String page = page("");

        assertThat(page, containsString("href=\"/console/usage\" aria-current=\"page\""));
        assertThat(page, containsString("data-day=\"" + today + "\" data-origin=\"crew\" data-tier=\"primary\""));
        assertThat(page, containsString("limit 98765.00 USD"));
        assertThat(page, not(containsString("Next month")));
    }

    @Test
    void anEarlierMonthHasItsOwnLinesAndNoLimit() {
        add(LocalDate.of(2025, 3, 14), UsageOrigin.HEARTBEAT);
        ConsoleAuth.session().formParam("perDay", "").formParam("perMonth", "98765").put(LIMITS).then().statusCode(200);

        String page = page("?month=2025-03");

        assertThat(page, containsString("March 2025"));
        assertThat(page, containsString("data-day=\"2025-03-14\" data-origin=\"heartbeat\""));
        assertThat(page, containsString("href=\"/console/usage?month=2025-02\""));
        assertThat(page, containsString("href=\"/console/usage?month=2025-04\""));
        assertThat(page, not(containsString("limit 98765")));
        assertThat(page("?month=2025-02"), containsString("No model was called in this month."));
    }

    @ParameterizedTest
    @ValueSource(strings = { "2025-13", "nonsense", "9999-12", "+999999999-12", "" })
    void aMonthThatDoesNotExistYetOrAtAllShowsThisOne(String month) {
        String page = ConsoleAuth.session().queryParam("month", month).get("/console/usage")
                .then().statusCode(200).extract().asString();

        assertThat(page, containsString("data-month=\"" + usage.today().toString().substring(0, 7) + "\""));
    }

    private void add(LocalDate day, UsageOrigin origin) {
        log.add(Map.of(new UsageKey(day, "primary", origin),
                new UsageTotals(1, 0, 1000, 200, 50, 1, new BigDecimal("0.0125"))));
    }

    private static String page(String query) {
        return ConsoleAuth.session().get("/console/usage" + query).then().statusCode(200).extract().asString();
    }
}
