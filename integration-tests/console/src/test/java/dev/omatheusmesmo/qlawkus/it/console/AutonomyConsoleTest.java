package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import java.time.Instant;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.agent.HeldMessagesStatus;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyPause;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomySource;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.quarkus.test.junit.QuarkusTest;

/** The owner sees on every page that autonomous work is paused, and ends the pause from there. */
@QuarkusTest
class AutonomyConsoleTest {

    private static final String BANNER = "autonomy-banner";
    private static final String RESUME = "hx-post=\"/api/admin/autonomy/resume\"";
    private static final String PAUSE = "hx-post=\"/api/admin/autonomy/pause\"";
    private static final String DISCARD = "hx-delete=\"/api/admin/messaging/held\"";
    private static final String HELD = ">Held</span>";

    @Inject
    AutonomyPause pause;

    @Inject
    DynamicTaskScheduler tasks;

    @Inject
    FakeHeldMessages messages;

    @AfterEach
    void resume() {
        pause.resume();
    }

    @Test
    void theOverviewOffersThePauseWhileWorkRuns() {
        String page = get("/console");

        assertThat(page, containsString(PAUSE));
        assertThat(page, not(containsString(RESUME)));
        assertThat(page, not(containsString(BANNER)));
    }

    @Test
    void theOverviewSaysWhatThePauseHeld() {
        pause.pause();
        pause.holds(AutonomySource.HEARTBEAT);
        pause.holds(AutonomySource.HEARTBEAT);

        String page = get("/console");

        assertThat(page, containsString("heartbeat 2"));
        assertThat(page, containsString(RESUME));
        assertThat(page, not(containsString(PAUSE)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "/console", "/console/chat", "/console/approvals", "/console/memory", "/console/config",
            "/console/schedule" })
    void everyPageCarriesTheBannerWithTheWayOut(String path) {
        pause.pause();

        String page = get(path);

        assertThat(page, containsString(BANNER));
        assertThat(page, containsString(RESUME));
    }

    @Test
    void aTaskIsHeldOnlyWhileThePauseLasts() {
        var task = tasks.create("autonomy-console", new TaskDestination("discord", "held-chat"), "Water the plants",
                "* * * * * ? *");
        try {
            assertThat(get("/console/schedule"), not(containsString(HELD)));
            assertThat(get("/console/overview/upcoming"), not(containsString(HELD)));

            pause.pause();

            assertThat(get("/console/schedule"), containsString(HELD));
            assertThat(get("/console/schedule"), containsString("data-held=\"true\""));
            assertThat(get("/console/overview/upcoming"), containsString(HELD));
        } finally {
            tasks.cancel(task.task().id());
        }
    }

    @Test
    void theOverviewShowsTheHeldMessagesAndDiscardsThem() {
        assertThat(get("/console"), not(containsString(DISCARD)));
        messages.hold(new HeldMessagesStatus(3, Map.of("routine", 3L), Map.of("quiet-hours", 3L),
                Instant.parse("2027-01-11T07:00:00Z")));

        String page = get("/console");
        assertThat(page, containsString("3 held"));
        assertThat(page, containsString("routine 3"));
        assertThat(page, containsString(DISCARD));

        ConsoleAuth.session().delete("/api/admin/messaging/held").then().statusCode(200).body("held", equalTo(0));
        assertThat(get("/console"), not(containsString(DISCARD)));
    }

    private static String get(String path) {
        return ConsoleAuth.session().get(path).then().statusCode(200).extract().asString();
    }
}
