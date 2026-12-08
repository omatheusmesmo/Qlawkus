package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/** With no Grafana URL configured the overview carries no observability links at all. */
@QuarkusTest
class ObservabilityLinksAbsentTest {

    @Test
    void overview_hasNoObservabilityCardWhenUnconfigured() {
        ConsoleAuth.session()
                .when().get("/console")
                .then().statusCode(200)
                .body(not(containsString("Observability")))
                .body(not(containsString("/explore")));
    }
}
