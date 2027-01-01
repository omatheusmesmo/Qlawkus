package dev.omatheusmesmo.qlawkus.it.console;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import dev.omatheusmesmo.qlawkus.task.TaskRuns;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Exercises the schedule page over HTTP: it lists the five background jobs sourced from the live
 * {@code Scheduler} and wires cron edits to the same runtime-toggles endpoint the config editor
 * uses, plus each job's existing manual-trigger endpoint.
 */
@QuarkusTest
@ConnectWireMock
class ScheduleConsoleTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";

    @Inject
    DynamicTaskScheduler tasks;
    @Inject
    ScheduledTaskStore store;
    @Inject
    WorkingMemoryStore memory;
    WireMock wiremock;

    @Test
    void authenticatedConsoleChatCanScheduleOnceForARestoredDiscordDestination() {
        String chatEndpoint = "/v1/chat/completions";
        String task = "Send the console scheduling test reminder.";
        var destination = new TaskDestination("discord", "restored-fixture-chat");
        var legacy = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + UUID.randomUUID(),
                "discord:restored-fixture-chat", destination, "Legacy reminder",
                "0 0 9 * * ? 2099", false, Instant.now(), TaskStatus.ACTIVE);
        String arguments = "{\\\"task\\\":\\\"" + task + "\\\",\\\"inMinutes\\\":\\\"5\\\",\\\"providerId\\\":\\\"discord\\\"}";
        String vector = "[" + "0.01,".repeat(1023) + "0.01]";

        memory.deleteMessages(ConversationId.SHARED);
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
        wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(okJson(
                "{\"data\":[{\"embedding\":" + vector + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(post(urlEqualTo(chatEndpoint)).atPriority(2).willReturn(okJson("""
                {"id":"call-reminder","object":"chat.completion","created":1,"model":"test",
                 "choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                 "tool_calls":[{"id":"schedule-1","type":"function","function":{"name":"scheduleTask","arguments":"%s"}},
                               {"id":"schedule-2","type":"function","function":{"name":"scheduleTask","arguments":"%s"}}]}}]}
                """.formatted(arguments, arguments))));
        wiremock.register(post(urlEqualTo(chatEndpoint)).atPriority(1)
                .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'tool')]"))
                .willReturn(
                        okJson("""
                                {"id":"finish-reminder","object":"chat.completion","created":1,"model":"test",
                                 "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"Reminder scheduled."}}]}
                                """)));
        try {
            store.save(legacy);
            assertEquals(1, tasks.restore().restored());
            given().auth().preemptive().basic(USER, PASS).contentType("application/json")
                    .body("{\"message\":\"Send me a simple reminder on Discord in five minutes.\"}")
                    .post("/api/chat/sync").then().statusCode(200).body(containsString("Reminder scheduled."));

            var reminders = tasks.list().stream().filter(view -> view.task().task().equals(task)).toList();
            assertEquals(1, reminders.size());
            var reminder = reminders.getFirst();
            assertEquals(destination, reminder.task().destination());
            assertTrue(reminder.task().oneShot());
            wiremock.verifyThat(1, postRequestedFor(urlEqualTo(chatEndpoint))
                    .withRequestBody(containing("Scheduled task " + reminder.task().id()))
                    .withRequestBody(containing("delivers to your Discord chat")));
        } finally {
            tasks.list().stream().filter(view -> view.task().id().equals(legacy.id()) || view.task().task().equals(task))
                    .forEach(view -> tasks.cancel(view.task().id()));
            wiremock.resetToDefaultMappings();
        }
    }

    @Test
    void scheduledTasksAppearWithTheirDestinationAndCanOnlyBeCancelledByAnAuthenticatedOwner() {
        var task = tasks.create("schedule-console", new TaskDestination("discord", "fixture-chat"),
                "Send the <agenda> summary", "0 0 6 * * ? *");
        String id = task.task().id();
        String path = "/api/admin/scheduled-tasks/" + id;
        try {
            ConsoleAuth.session().when().get("/console/schedule").then()
                    .statusCode(200)
                    .body(containsString("Agent-scheduled tasks"))
                    .body(containsString("Send the &lt;agenda&gt; summary"))
                    .body(containsString("0 0 6 * * ? *"))
                    .body(containsString("fixture-chat"))
                    .body(containsString(tasks.zone().getId()))
                    .body(containsString("hx-post=\"" + path + "/run\""))
                    .body(containsString("data-confirm-action=\"Run task now\""))
                    .body(containsString("hx-delete=\"" + path + "\""));

            given().when().delete(path).then().statusCode(401);
            given().auth().preemptive().basic(USER, PASS).when().delete("/api/admin/scheduled-tasks/memory-review")
                    .then().statusCode(404);
            ConsoleAuth.session().when().delete(path).then().statusCode(204);
            ConsoleAuth.session().when().get("/console/schedule").then()
                    .statusCode(200)
                    .body(not(containsString("fixture-chat")))
                    .body(containsString("No tasks are scheduled by the agent."))
                    .body(containsString("qlawkus.memory-review.cron"));
        } finally {
            tasks.cancel(id);
        }
    }

    @Test
    void onlyTheOwnerResumesAPausedTask() {
        var paused = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + "paused-fixture", "schedule-console",
                new TaskDestination("discord", "fixture-chat"), "Send the summary", "0 0 6 * * ? *", false, Instant.now(),
                TaskStatus.PAUSED);
        String path = "/api/admin/scheduled-tasks/" + paused.id() + "/resume";
        store.save(paused);
        tasks.restore();
        try {
            ConsoleAuth.session().when().get("/console/schedule").then()
                    .statusCode(200)
                    .body(containsString(">Paused</span>"))
                    .body(containsString("hx-post=\"/api/admin/scheduled-tasks/" + paused.id() + "/run\""))
                    .body(containsString("hx-post=\"" + path + "\""));

            given().when().post(path).then().statusCode(401);
            ConsoleAuth.session().when().post(path).then().statusCode(204);
            ConsoleAuth.session().when().post(path).then().statusCode(404);

            ConsoleAuth.session().when().get("/console/schedule").then()
                    .statusCode(200)
                    .body(not(containsString("hx-post=\"" + path + "\"")));
        } finally {
            tasks.cancel(paused.id());
        }
    }

    @Test
    void aOneTimeTaskThatARestartCutIsShownAsInterrupted() {
        ScheduledTask cut = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + "interrupted-fixture", "schedule-console",
                TaskDestination.CONVERSATION, "Example bill", "0 0 12 15 6 ? 2020", true, Instant.now(), TaskStatus.ACTIVE)
                .withRuns(new TaskRuns(LocalDate.now(), 1, 0));
        store.save(cut);
        tasks.restore();
        try {
            ConsoleAuth.session().when().get("/console/schedule").then()
                    .statusCode(200)
                    .body(containsString("it may have partly run"))
                    .body(containsString(">Interrupted</span>"))
                    .body(not(containsString("hx-post=\"/api/admin/scheduled-tasks/" + cut.id() + "/run\"")));
        } finally {
            tasks.cancel(cut.id());
        }
    }

    @Test
    void page_requiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/schedule");
    }

    @Test
    void page_listsAllFiveJobsWithCronAndTriggers() {
        ConsoleAuth.session()
                .when().get("/console/schedule")
                .then().statusCode(200)
                .body(containsString("<h1>Schedule</h1>"))
                .body(containsString("qlawkus.memory-review.cron"))
                .body(containsString("qlawkus.memory-curation.cron"))
                .body(containsString("qlawkus.consolidator.cron"))
                .body(containsString("qlawkus.skills.curation.cron"))
                .body(containsString("qlawkus.skills.lifecycle.cron"))
                .body(containsString("hx-post=\"/api/admin/memory/review\""))
                .body(containsString("hx-post=\"/api/admin/memory/curate\""))
                .body(containsString("hx-post=\"/api/admin/memory/consolidate\""))
                .body(containsString("hx-post=\"/api/admin/skills/curate\""))
                .body(containsString("hx-post=\"/api/admin/skills/lifecycle\""))
                .body(containsString("hx-put=\"/api/admin/runtime-toggles\""));
    }

    @Test
    void page_showsTheLastReportedRedeploy() {
        given().auth().preemptive().basic(USER, PASS)
                .contentType("application/json")
                .body("""
                        {"startedAt":"2026-10-01T12:00:00Z","outcome":"failure","failedPhase":"restart",
                         "phases":{"fetch":120,"promote":4,"build":61500,"restart":2300},
                         "message":"rollout <b>timed out</b>"}
                        """)
                .when().post("/api/admin/composition/redeploys")
                .then().statusCode(201);

        ConsoleAuth.session()
                .when().get("/console/schedule")
                .then().statusCode(200)
                .body(containsString("Last redeploy"))
                .body(containsString("failure"))
                .body(containsString("failed in restart"))
                .body(containsString("61.5 s"))
                .body(containsString("120 ms"))
                .body(containsString("rollout &lt;b&gt;timed out&lt;/b&gt;"))
                .body(not(containsString("hx-post=\"/api/admin/composition/redeploys\"")));
    }

    @Test
    void sharedNav_linksTheSchedulePage() {
        ConsoleAuth.session()
                .when().get("/console/config")
                .then().statusCode(200)
                .body(containsString("href=\"/console/schedule\""));
    }

    @Test
    void cronEdit_roundTripsThroughTheRuntimeToggleFile() {
        given().auth().preemptive().basic(USER, PASS)
                .contentType("application/x-www-form-urlencoded")
                .formParam("property", "qlawkus.memory-review.cron")
                .formParam("value", "0 15 4 * * ?")
                .when()
                .put("/api/admin/runtime-toggles")
                .then()
                .statusCode(204);

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/runtime-toggles")
                .then().statusCode(200)
                .body("'qlawkus.memory-review.cron'", equalTo("0 15 4 * * ?"));

        given().auth().preemptive().basic(USER, PASS)
                .when()
                .delete("/api/admin/runtime-toggles?property=qlawkus.memory-review.cron")
                .then()
                .statusCode(204);
    }

    @Test
    void scheduledCrewTemplateAppearsOnSchedulePageAndFiresDirectlyWithoutLlmTurn() {
        String templateId = "sched-" + UUID.randomUUID().toString().substring(0, 8);
        given().auth().preemptive().basic(USER, PASS).contentType("application/json")
                .body("""
                        {"id":"%s","title":"Scheduled Audit","placeholders":["repo"],"confirmed":true,
                         "tasks":[{"name":"inspect","brief":"Check the repo in Inputs.","access":"read","tools":["readFile"]}]}
                        """.formatted(templateId))
                .post("/api/admin/crew-templates")
                .then().statusCode(201);

        String taskId = null;
        try {
            var view = tasks.createCrewTemplate("telegram:42", new TaskDestination("telegram", "42"),
                    templateId, Map.of("repo", "acme/app"), "0 0 9 * * ? 2099");
            taskId = view.task().id();

            ConsoleAuth.session().when().get("/console/schedule").then()
                    .statusCode(200)
                    .body(containsString("crew: " + templateId))
                    .body(not(containsString("acme/app")));

            wiremock.resetToDefaultMappings();
            wiremock.resetRequests();
            String vector = "[" + "0.01,".repeat(1023) + "0.01]";
            wiremock.register(post(urlEqualTo("/v1/embeddings")).willReturn(okJson(
                    "{\"data\":[{\"embedding\":" + vector
                            + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
            wiremock.register(post(urlEqualTo("/v1/chat/completions")).atPriority(2)
                    .withRequestBody(containing("You are a background worker in a crew"))
                    .willReturn(
                            okJson("""
                                    {"id":"w1","object":"chat.completion","created":1,"model":"test",
                                     "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"Worker checked acme/app."}}]}
                                    """)));
            wiremock.register(post(urlEqualTo("/v1/chat/completions")).atPriority(1)
                    .withRequestBody(containing("This message was written by the system"))
                    .willReturn(
                            okJson("""
                                    {"id":"s1","object":"chat.completion","created":1,"model":"test",
                                     "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"Scheduled audit done."}}]}
                                    """)));

            tasks.fire(taskId);

            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < deadline) {
                var crews = given().auth().preemptive().basic(USER, PASS).get("/api/admin/crews")
                        .then().statusCode(200).extract().jsonPath();
                if (crews.getList("$").stream().anyMatch(item -> "Scheduled Audit".equals(((Map<?, ?>) item).get("title"))
                        && "DONE".equals(((Map<?, ?>) ((List<?>) ((Map<?, ?>) item).get("workers")).get(0)).get("state")))) {
                    break;
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            wiremock.verifyThat(0, postRequestedFor(urlEqualTo("/v1/chat/completions"))
                    .withRequestBody(containing("A task the owner asked you to schedule is due now")));
        } finally {
            if (taskId != null) {
                tasks.cancel(taskId);
            }
            given().auth().preemptive().basic(USER, PASS).delete("/api/admin/crew-templates/" + templateId);
        }
    }
}
