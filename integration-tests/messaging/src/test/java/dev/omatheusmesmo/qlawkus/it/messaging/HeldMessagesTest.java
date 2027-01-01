package dev.omatheusmesmo.qlawkus.it.messaging;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.specification.RequestSpecification;

/** The quiet hours as the owner sets them, which cover the time the test runs at. */
@QuarkusTest
@TestProfile(HeldMessagesTest.Night.class)
class HeldMessagesTest {

    private static final String HELD = "/api/admin/messaging/held";

    @Inject
    Event<WorkflowResultReadyEvent> results;

    @Test
    void aRoutineAtNightWaitsUntilTheOwnerDiscardsIt() {
        owner().delete(HELD).then().statusCode(200);

        results.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.ROUTINE, "telegram", "42", "Good evening"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> owner().get(HELD).then().statusCode(200)
                .body("held", equalTo(1)).body("origins.routine", equalTo(1)).body("reasons.'quiet-hours'", equalTo(1))
                .body("nextRelease", notNullValue()));
        owner().delete(HELD).then().statusCode(200).body("held", equalTo(0)).body("origins", anEmptyMap())
                .body("nextRelease", nullValue());
    }

    @Test
    void onlyTheOwnerSeesAndDiscardsWhatWaits() {
        given().get(HELD).then().statusCode(401);
        given().delete(HELD).then().statusCode(401);
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    public static class Night implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            LocalTime now = LocalTime.now(ZoneOffset.UTC);
            DateTimeFormatter format = DateTimeFormatter.ofPattern("HH:mm");
            return Map.of("qlawkus.agent.timezone", "UTC",
                    "qlawkus.messaging.quiet-hours.start", format.format(now.minusHours(1)),
                    "qlawkus.messaging.quiet-hours.end", format.format(now.plusHours(6)),
                    "quarkus.security.users.embedded.enabled", "true",
                    "quarkus.security.users.embedded.plain-text", "true",
                    "quarkus.security.users.embedded.users.qlawkus", "qlawkus-test",
                    "quarkus.security.users.embedded.roles.qlawkus", "admin",
                    "quarkus.http.auth.basic", "true");
        }
    }
}
