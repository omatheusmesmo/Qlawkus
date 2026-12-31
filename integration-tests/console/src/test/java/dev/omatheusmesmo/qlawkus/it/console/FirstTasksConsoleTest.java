package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.Cookie;

import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** The life of the first tasks on a new agent, in the order an owner goes through it: pick one, do it, put the rest away. */
@QuarkusTest
@ConnectWireMock
@WithPlaywright
@QuarkusTestResource(value = FirstTasksConsoleTest.NewAgent.class, restrictToAnnotatedClass = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FirstTasksConsoleTest {

    private static final String REMEMBER = "Remember that I like short answers with the conclusion first.";
    private static final String TICKED = "class=\"first-task is-done\" data-first-task=\"%s\"";
    private static final String UNTICKED = "class=\"first-task\" data-first-task=\"%s\"";

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    WireMock wiremock;

    @Test
    @Order(1)
    void aNewAgentSuggestsOnlyWhatItCanDo() {
        for (String page : List.of("/console", "/console/chat")) {
            ConsoleAuth.session().get(page).then().statusCode(200)
                    .body(containsString(UNTICKED.formatted("remember")))
                    .body(containsString(UNTICKED.formatted("reminder")))
                    .body(containsString(UNTICKED.formatted("files")))
                    .body(not(containsString("data-first-task=\"calendar\"")))
                    .body(not(containsString("data-first-task=\"mail\"")));
        }
        ConsoleAuth.assertPostRequiresLogin("/console/first-tasks/dismiss");
    }

    /** The main session is written with its first message, and until then the choice of session must not look empty. */
    @Test
    @Order(1)
    void theChatNamesItsSessionBeforeTheFirstMessage() {
        ConsoleAuth.session().get("/console/chat").then()
                .body(containsString("<option value=\"qlawkus-shared\" selected>qlawkus-shared</option>"));
    }

    @Test
    @Order(2)
    void aTaskWritesItsMessageAndTheOwnerSendsIt() {
        AtomicInteger sent = new AtomicInteger();
        Page page = open("console");
        page.route("**/api/chat", route -> {
            sent.incrementAndGet();
            route.abort();
        });

        page.locator("[data-first-task=remember] a").click();
        Locator box = page.locator("#chat-input");
        assertThat(box).hasValue(REMEMBER);
        assertThat(box).isFocused();
        assertThat(page.locator("#chat-send")).isEnabled();

        page.locator("[data-first-task=files] button").click();
        assertThat(box).hasValue("List the files in your workspace.");
        assertThat(box).isFocused();

        page.setViewportSize(320, 640);
        assertEquals(0, page.evaluate("Math.max(0, document.documentElement.scrollWidth - innerWidth)"));
        assertEquals(0, sent.get(), "nothing is sent before the owner sends it");
    }

    @Test
    @Order(3)
    void aTaskIsTickedOnlyWhenItsToolDidIt() {
        ask("first-task-refused", "The build is currently failing");
        ConsoleAuth.session().get("/console").then().body(containsString(UNTICKED.formatted("remember")));

        ask("first-task-done", "User prefers short answers");
        ConsoleAuth.session().get("/console").then()
                .body(containsString(TICKED.formatted("remember")))
                .body(containsString(UNTICKED.formatted("reminder")));
    }

    @Test
    @Order(4)
    void hidingThemPutsThemAwayInBothPages() {
        Page page = open("console");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Hide these")).click();
        assertThat(page.locator("#first-tasks-panel")).hasCount(0);

        for (String path : List.of("/console", "/console/chat?firstTask=files")) {
            ConsoleAuth.session().get(path).then().statusCode(200)
                    .body(not(containsString("data-first-task")))
                    .body(not(containsString("List the files in your workspace.")));
        }
    }

    private Page open(String path) {
        context.addCookies(List.of(new Cookie("quarkus-credential", ConsoleAuth.login("qlawkus", "qlawkus-test"))
                .setDomain(base.getHost()).setPath("/")));
        Page page = context.newPage();
        page.navigate(base + path);
        return page;
    }

    /**
     * One turn in which the model asks to remember {@code fact} and then answers. The answer is taken back at the end: the
     * call stays in the conversation, so it would also match the next turn and end it before its own call.
     */
    private void ask(String marker, String fact) {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions")).atPriority(2)
                .withRequestBody(WireMock.containing(marker))
                .willReturn(WireMock.okJson(completion("""
                        "content":null,"tool_calls":[{"id":"call-%s","type":"function","function":
                          {"name":"rememberFact","arguments":"{\\"fact\\":\\"%s\\"}"}}]""".formatted(marker, fact),
                        "tool_calls"))));
        StubMapping answer = wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions")).atPriority(1)
                .withRequestBody(WireMock.containing("\"call-" + marker + "\""))
                .willReturn(WireMock.okJson(completion("\"content\":\"answered\"", "stop"))));

        given().auth().preemptive().basic("qlawkus", "qlawkus-test").contentType("application/json")
                .body(Map.of("message", marker)).post("/api/chat/sync").then().statusCode(200)
                .body(containsString("answered"));
        wiremock.removeStubMapping(answer);
    }

    private static String completion(String message, String reason) {
        return """
                {"id":"chatcmpl-1","object":"chat.completion","created":1,"model":"m","choices":[{"index":0,
                 "message":{"role":"assistant",%s},"finish_reason":"%s"}],
                 "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}""".formatted(message, reason);
    }

    /** Roots of its own, so the conversations of the other tests do not make this agent one already in use. */
    public static class NewAgent implements QuarkusTestResourceLifecycleManager {
        @Override
        public Map<String, String> start() {
            Path root = Path.of("target", "first-tasks", UUID.randomUUID().toString()).toAbsolutePath();
            return Map.of("qlawkus.agent.state.root", root.resolve("state").toString(),
                    "qlawkus.agent.working-memory.root", root.resolve("memory").toString(),
                    "qlawkus.agent.facts.root", root.resolve("facts").toString());
        }

        @Override
        public void stop() {
        }
    }
}
