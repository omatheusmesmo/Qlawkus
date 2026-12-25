package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
@TestProfile(ScheduleTemplateConsoleTest.CatalogProfile.class)
class ScheduleTemplateConsoleTest {
    public static class CatalogProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.console.schedule.templates-file",
                    "src/test/resources/schedule-escaping-fixture.json");
        }
    }

    @Test
    void escapesCustomTemplateTextInTheRenderedPage() {
        session(ConsoleAuth.login("qlawkus", "qlawkus-test")).get("/console/schedule").then().statusCode(200)
                .body(containsString("value=\"escaping-fixture\""))
                .body(containsString("data-prompt=\"Review &quot;quoted&quot; &lt;notes&gt;.\""))
                .body(containsString("data-description=\"Show &quot;quoted&quot; &lt;details&gt;.\""))
                .body(containsString("Escaping &lt;fixture&gt;"))
                .body(not(containsString("Escaping <fixture>")));
    }

    @Inject
    DynamicTaskScheduler tasks;
    @Inject
    ScheduledTaskStore store;
    @InjectMock
    OwnerChatDirectory chats;
    @InjectMock
    AgentRunner agent;
    @InjectMock
    ConversationLifecycle lifecycle;

    @Test
    void createsAndFiresTheEditedTaskForTheSelectedChat() {
        var chat = new OwnerChat("discord", "template-fixture-chat", Instant.now());
        when(chats.knownChats()).thenReturn(List.of(chat));
        when(agent.chat(anyString(), anyString())).thenReturn("");
        String prompt = "Summarize the edited <fixture> notes.";

        String cookie = ConsoleAuth.login("qlawkus", "qlawkus-test");
        session(cookie).get("/console/schedule").then().statusCode(200)
                .body(containsString("Weekly review"))
                .body(containsString("Needs Google Calendar"))
                .body(containsString(chat.chatId()));

        try {
            session(cookie).contentType("application/x-www-form-urlencoded")
                    .formParam("template", "weekly-review").formParam("time", "17:35")
                    .formParam("days", "FRI").formParam("destination", "discord:" + chat.chatId()).formParam("prompt", prompt)
                    .post("/console/schedule/from-template").then().statusCode(204);

            var view = tasks.list().stream().filter(item -> prompt.equals(item.task().task())).findFirst().orElseThrow();
            assertEquals(new TaskDestination("discord", chat.chatId()), view.task().destination());
            assertEquals("0 35 17 ? * FRI *", view.task().cron());
            var nextRun = view.nextFire().atZone(tasks.zone());
            assertEquals(DayOfWeek.FRIDAY, nextRun.getDayOfWeek());
            assertEquals(LocalTime.of(17, 35), nextRun.toLocalTime());
            assertTrue(store.loadAll().contains(view.task()));
            tasks.fire(view.task().id());
            verify(agent).chat(eq(view.task().memoryId()), contains(prompt));
        } finally {
            tasks.list().stream().filter(view -> prompt.equals(view.task().task()))
                    .forEach(view -> tasks.cancel(view.task().id()));
        }
    }

    @Test
    void rejectsAnUnavailableTemplate() {
        session(ConsoleAuth.login("qlawkus", "qlawkus-test")).contentType("application/x-www-form-urlencoded")
                .formParam("template", "morning-summary").formParam("time", "08:00")
                .formParam("days", "MON").formParam("destination", "discord:fixture").formParam("prompt", "Check my calendar.")
                .post("/console/schedule/from-template").then().statusCode(400)
                .body(containsString("Choose an available template."));
    }

    private static RequestSpecification session(String cookie) {
        return given().cookie("quarkus-credential", cookie);
    }
}
