package dev.omatheusmesmo.qlawkus.app;

import static java.util.Map.entry;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.specialists.CrewTemplateService;
import dev.omatheusmesmo.qlawkus.specialists.CrewTemplateService.TaskInput;
import dev.omatheusmesmo.qlawkus.specialists.CrewTemplateService.TemplateInput;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;
import dev.omatheusmesmo.qlawkus.tool.worktree.GitWorktrees;
import dev.omatheusmesmo.qlawkus.tools.mcp.McpConnection;
import dev.omatheusmesmo.qlawkus.tools.mcp.McpRegistry;
import dev.omatheusmesmo.qlawkus.tools.mcp.McpTransport;
import dev.omatheusmesmo.qlawkus.tools.skillhub.HttpSkillHub;
import dev.omatheusmesmo.qlawkus.tools.skillhub.SkillPreview;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls every tool marked {@link ViewOf} of the reference distribution on something that exists, and compares every file
 * the agent keeps before and after. A new view fails until it has a row in {@code looks()}.
 */
@QuarkusTest
@TestProfile(ViewsChangeNothingTest.OnFiles.class)
@QuarkusTestResource(value = ScriptedModel.class, restrictToAnnotatedClass = true)
class ViewsChangeNothingTest {

    private static final String CONVERSATION = "views";
    private static final Duration QUIET = Duration.ofMillis(300);
    private static final Duration PATIENCE = Duration.ofSeconds(30);

    /** Without the database, where the use of a skill would be written out of sight of this test. */
    public static class OnFiles implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.cognition.backend", "markdown");
        }
    }

    /** Answers a preview without the network. */
    private static final class OfflineSkillHub extends HttpSkillHub {

        OfflineSkillHub() {
            super(null, null, null, null, null, null);
        }

        @Override
        public SkillPreview preview(String source, String skill, String script) {
            return new SkillPreview(new Skill("remote-steps", "A remote example", "1. Follow the remote example."),
                    List.of(), Optional.empty(), List.of());
        }
    }

    /** One call of a view and a text its answer has, which proves that it showed the thing and did not refuse. */
    private record Look(String arguments, String shows) {
    }

    @Inject
    BeanManager beans;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    AdminAuthConfig admin;

    @Inject
    CrewTemplateService templates;

    @Inject
    McpRegistry mcp;

    @Inject
    HttpSkillHub hub;

    @Inject
    GitWorktrees worktrees;

    @ConfigProperty(name = "qlawkus.agent.state.root")
    Path state;

    @ConfigProperty(name = "qlawkus.skills.roots")
    Path skills;

    @BeforeEach
    void talkAsTheOwner() {
        delivery.restore(new AgentDeliveryContext.Snapshot(CONVERSATION, null, null, admin.username(), false, null));
    }

    @AfterEach
    void leave() {
        worktrees.list().forEach(worktree -> worktrees.remove(worktree.path()));
        delivery.clear();
    }

    @Test
    void lookingAtAnythingLeavesEveryFileAsItWas() throws IOException {
        Map<String, List<Look>> looks = looks();
        Set<String> views = toolMethods().filter(method -> method.isAnnotationPresent(ViewOf.class)).map(Method::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(new TreeSet<>(looks.keySet()), views, "Add a row for the new view in looks()");

        List<String> changes = new ArrayList<>();
        looks.forEach((view, calls) -> calls.forEach(look -> {
            Map<String, String> before = settledFiles();
            String shown = call(view, look.arguments());
            Map<String, String> after = settledFiles();

            assertTrue(shown.contains(look.shows()), view + " answered: " + shown);
            changed(before, after).forEach(file -> changes.add(view + " changed " + file));
        }));
        assertEquals(List.of(), changes);
    }

    private Map<String, List<Look>> looks() throws IOException {
        call("createOrUpdateSkill", """
                {"name":"example-steps","description":"An example","instructions":"1. Follow the example."}""");
        Path script = skills.resolve("example-steps").resolve("scripts").resolve("example.sh");
        Files.createDirectories(script.getParent());
        Files.writeString(script, "echo example-script\n");
        QuarkusMock.installMockForInstance(new OfflineSkillHub(), hub);
        call("createSpecialist", """
                {"id":"example-reader","instructions":"Read the example closely."}""");
        templates.create(new TemplateInput("example-plan", "Example plan",
                List.of(new TaskInput("read", "Read the example brief.", "read", List.of(), null, List.of(), false)),
                List.of(), true));
        mcp.put(new McpConnection("example-server", McpTransport.HTTP, false, "https://example.com/mcp", List.of(), Map.of(),
                Map.of(), null));
        call("scheduleTask", """
                {"task":"Water the example plant","cron":"0 0 9 ? * MON *"}""");
        call("createWorktree", "{\"repository\":\"" + repository() + "\",\"branch\":\"example-task\"}");
        String job = JsonMapper.shared().readTree(call("startJob", """
                {"command":"echo example-output","label":"example"}""")).path("id").asString();
        String terminal = call("startSession", """
                {"command":"echo example-terminal; cat"}""");
        String crew = call("startCrew", """
                {"title":"Example","tasks":[{"name":"read","brief":"Say something short.","access":"read"}]}""")
                .replaceFirst("(?s)^\\w+ crew (\\S+) with.*$", "$1");

        String jobId = "{\"id\":\"" + job + "\"}";
        String terminalId = "{\"sessionId\":\"" + terminal + "\"}";
        String crewId = "{\"id\":\"" + crew + "\"}";
        settles("jobStatus", jobId, "exited");
        settles("readSession", terminalId, "example-terminal");
        settles("crewStatus", crewId, "read: DONE");

        return new TreeMap<>(Map.ofEntries(
                entry("viewSkill", List.of(new Look("{\"name\":\"example-steps\"}", "Follow the example"),
                        new Look("{\"name\":\"example-steps\",\"script\":\"example.sh\"}", "example-script"))),
                entry("previewSkill", List.of(new Look("{\"source\":\"acme/skills\"}", "Follow the remote example"))),
                entry("viewSpecialist", List.of(new Look("{\"id\":\"example-reader\"}", "Read the example closely"))),
                entry("viewCrewTemplate", List.of(new Look("{\"id\":\"example-plan\"}", "Read the example brief"))),
                entry("listMcpConnections", List.of(new Look("{}", "example-server"))),
                entry("listScheduledTasks", List.of(new Look("{}", "Water the example plant"))),
                entry("viewPermissions", List.of(new Look("{}", "Any group: read allow"),
                        new Look("{\"tool\":\"runCommand\"}", "Tool runCommand (group shell, execute)"))),
                entry("viewRoutines", List.of(new Look("{}", "weekly report | off"))),
                entry("heartbeatStatus", List.of(new Look("{}", "Checklist:"))),
                entry("readFile", List.of(new Look("{\"path\":\"pom.xml\"}", "qlawkus-app"))),
                entry("listWorktrees", List.of(new Look("{}", "example-task"))),
                entry("jobOutput", List.of(new Look(jobId, "example-output"))),
                entry("readSession", List.of(new Look(terminalId, "example-terminal"))),
                entry("crewStatus", List.of(new Look(crewId, "Scripted reply")))));
    }

    /** A repository with one commit inside the workspace, which is the folder of this module. */
    private static Path repository() throws IOException {
        Path repository = Files.createTempDirectory(Path.of("target").toAbsolutePath(), "example-repository");
        git(repository, "init", "-q");
        git(repository, "-c", "user.name=Example", "-c", "user.email=example@example.com", "-c", "commit.gpgsign=false",
                "-c", "core.hooksPath=/dev/null", "commit", "-q", "--allow-empty", "-m", "Example");
        return repository;
    }

    private static void git(Path directory, String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of("git", "-C", directory.toString()));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).inheritIO().start();
        assertEquals(0, process.onExit().join().exitValue(), "git " + String.join(" ", arguments));
    }

    /** Waits on this thread, because the tools find the owner and the conversation in it. */
    private void settles(String tool, String arguments, String text) {
        await().pollInSameThread().atMost(PATIENCE).until(() -> call(tool, arguments), answer -> answer.contains(text));
    }

    /** Runs the tool itself, without a turn around it, because a turn writes the conversation. */
    private String call(String tool, String arguments) {
        Method method = toolMethods().filter(candidate -> candidate.getName().equals(tool)).findFirst().orElseThrow();
        Bean<?> bean = beanOf(method.getDeclaringClass());
        Object target = beans.getReference(bean, bean.getBeanClass(), beans.createCreationalContext(bean));
        return new DefaultToolExecutor(target, method).execute(
                ToolExecutionRequest.builder().id(tool).name(tool).arguments(arguments).build(), CONVERSATION);
    }

    private Stream<Method> toolMethods() {
        return toolBeans().flatMap(bean -> Arrays.stream(bean.getBeanClass().getMethods()))
                .filter(method -> method.isAnnotationPresent(Tool.class));
    }

    private Bean<?> beanOf(Class<?> type) {
        return toolBeans().filter(bean -> bean.getBeanClass() == type).findFirst().orElseThrow();
    }

    private Stream<Bean<?>> toolBeans() {
        return beans.getBeans(Object.class, Any.Literal.INSTANCE).stream()
                .filter(bean -> bean.getTypes().contains(bean.getBeanClass()));
    }

    private static Set<String> changed(Map<String, String> before, Map<String, String> after) {
        return Stream.concat(before.keySet().stream(), after.keySet().stream())
                .filter(file -> !before.getOrDefault(file, "").equals(after.getOrDefault(file, "")))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** The files once nothing in the background writes any more. */
    private Map<String, String> settledFiles() {
        AtomicReference<Map<String, String>> last = new AtomicReference<>(files());
        await().pollDelay(QUIET).pollInterval(QUIET).atMost(PATIENCE).until(() -> {
            Map<String, String> now = files();
            return now.equals(last.getAndSet(now));
        });
        return last.get();
    }

    /** Every file and folder under the home of the test, with what is in it. */
    private Map<String, String> files() {
        Path home = state.getParent();
        try (Stream<Path> paths = Files.walk(home)) {
            return paths.collect(Collectors.toMap(path -> home.relativize(path).toString(),
                    ViewsChangeNothingTest::fingerprint, (one, other) -> one, TreeMap::new));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String fingerprint(Path path) {
        try {
            return Files.isRegularFile(path)
                    ? HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)))
                    : "folder";
        } catch (IOException e) {
            return "gone";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
