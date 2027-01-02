package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.json.JsonMapper;

class RoleToolsTest {

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
    private static final CrewOrigin ORIGIN = new CrewOrigin("telegram:42", "telegram", "42");
    private static final ToolAccessRegistry TOOLS = new ToolAccessRegistry(List.of(
            read("listEvents"),
            read("readUsage"),
            read("readFile"),
            new ToolAccessEntry("writeFile", AccessClass.UPDATE, AccessSource.DECLARED, "pkg.FileTool#writeFile"),
            new ToolAccessEntry("runCommand", AccessClass.EXECUTE, AccessSource.DECLARED, "pkg.ShellTool#runCommand"),
            new ToolAccessEntry("leakyRead", AccessClass.READ, AccessSource.DECLARED, "pkg.Leaky#leakyRead",
                    Egress.ALWAYS)));

    @TempDir
    Path state;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor();
    private final List<MessageCardReadyEvent> notices = new CopyOnWriteArrayList<>();

    @AfterAll
    static void closeValidator() {
        VALIDATORS.close();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        timers.shutdownNow();
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }

    @Test
    void taskGrantForRoleWithToolsIsAlwaysReadAndExactlyTheRoleList() {
        ShippedSpecialist role = new ShippedSpecialist("usage-reader", "Reads usage totals",
                "Call readUsage.", "Data and operations", null, true, List.of("readUsage"));
        SpecialistCatalog catalog = catalog(List.of(role));
        CrewService service = service(catalog, TOOLS);

        CrewTask task = new CrewTask("check", "Check last week.", "execute", List.of("runCommand", "readFile"),
                null, null, false, null, null, "usage-reader");
        Crew started = service.start("Usage", List.of(task), ORIGIN);
        await(() -> service.status(started.id()).settled());

        CrewGrant grant = service.status(started.id()).workers().getFirst().grant();
        assertEquals(CrewAccess.READ, grant.access());
        assertEquals(List.of("readUsage"), grant.tools());
    }

    @Test
    void missingToolIsRefusedAtPlanTimeAndNamesTheTool() {
        ShippedSpecialist role = new ShippedSpecialist("calendar-check", "Checks calendar",
                "Call listEvents.", "Everyday", null, true, List.of("listEvents"));
        SpecialistCatalog catalog = catalog(List.of(role));
        ToolAccessRegistry withoutCalendar = new ToolAccessRegistry(List.of(read("readUsage")));
        CrewService service = service(catalog, withoutCalendar);

        CrewTask task = new CrewTask("check", "Check this week.", null, null, null, null, false, null, null,
                "calendar-check");
        SpecialistProblem refused = assertThrows(SpecialistProblem.class,
                () -> service.start("Calendar", List.of(task), ORIGIN));

        assertEquals(409, refused.status());
        assertTrue(refused.getMessage().contains("listEvents"), refused.getMessage());
        assertTrue(service.list().isEmpty());
    }

    @Test
    void nonReadOrEgressToolIsRefusedAtPlanTime() {
        ShippedSpecialist writer = new ShippedSpecialist("bad-writer", "Writes", "Write.", "Everyday", null, true,
                List.of("writeFile"));
        ShippedSpecialist leaky = new ShippedSpecialist("bad-leak", "Leaks", "Leak.", "Everyday", null, true,
                List.of("leakyRead"));
        CrewService service = service(catalog(List.of(writer, leaky)), TOOLS);

        assertTrue(assertThrows(SpecialistProblem.class,
                () -> service.start("Write", List.of(new CrewTask("a", "Do.", null, null, null, null, false, null, null,
                        "bad-writer")), ORIGIN))
                .getMessage().contains("writeFile"));
        assertTrue(assertThrows(SpecialistProblem.class,
                () -> service.start("Leak", List.of(new CrewTask("b", "Do.", null, null, null, null, false, null, null,
                        "bad-leak")), ORIGIN))
                .getMessage().contains("leakyRead"));
        assertTrue(service.list().isEmpty());
    }

    @Test
    void availabilityOffersOnlyTheRolesToolsAndRespectsLiveClass() {
        CountDownLatch gate = new CountDownLatch(1);
        ShippedSpecialist role = new ShippedSpecialist("calendar-check", "Checks calendar",
                "Call listEvents.", "Everyday", null, true, List.of("listEvents"));
        CrewService service = new CrewService(settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20),
                new CrewStore(state.resolve("crews")), null, (conversation, prompt, origin) -> {
                    try {
                        gate.await();
                    } catch (InterruptedException stop) {
                        throw new IllegalStateException(stop);
                    }
                    return "ok";
                }, prompt -> "", executor, notices::add, event -> {
                }, reply -> {
                }, event -> {
                }, event -> {
                }, text -> text, Clock.systemUTC(), 0, timers, AgentMeters.disabled(),
                List.of(SpecialistsConfig.Tier.DEFAULT), CrewTracing.disabled(), null, null, AutonomyGate.OPEN, null,
                catalog(List.of(role)), TOOLS);
        Crew started = service.start("Cal", List.of(new CrewTask("a", "Look.", null, null, null, null, false, null, null,
                "calendar-check")), ORIGIN);
        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set("qlawkus-crew-" + started.id() + "-a", null, null);
        Map<String, AccessClass> live = Map.of("listEvents", AccessClass.READ, "readFile", AccessClass.READ,
                "readUsage", AccessClass.READ, "writeFile", AccessClass.UPDATE, "runCommand", AccessClass.EXECUTE);
        CrewToolAvailability availability = new CrewToolAvailability(
                settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20), service, delivery,
                tool -> live.getOrDefault(tool, AccessClass.EXECUTE));

        assertTrue(availability.isOffered("listEvents"));
        assertFalse(availability.isOffered("readFile"), "must not fall back to all read tools");
        assertFalse(availability.isOffered("readUsage"), "must not fall back to all read tools");
        assertFalse(availability.isOffered("writeFile"));
        assertFalse(availability.isOffered("runCommand"));

        gate.countDown();
        await(() -> service.status(started.id()).settled());
    }

    @Test
    void templateServiceAppliesRoleReadToolsAndRefusesMissingTool() {
        ShippedSpecialist role = new ShippedSpecialist("usage-reader", "Reads usage",
                "Call readUsage.", "Data and operations", null, true, List.of("readUsage"));
        SpecialistCatalog catalog = catalog(List.of(role));
        CrewService service = service(catalog, TOOLS);
        CrewTemplateStore store = new CrewTemplateStore(state.resolve("crew-templates.json"), JsonMapper.builder().build());
        CrewTemplateService templates = new CrewTemplateService(store, service, catalog,
                TestSettings.of(SpecialistsConfig.Tier.DEFAULT), redactor(), null, Clock.systemUTC(), TOOLS);

        CrewTemplate created = templates.create(new CrewTemplateService.TemplateInput(
                "usage-tpl", "Usage", List.of(new CrewTemplateService.TaskInput("check", "Look.", "write",
                        List.of("writeFile"), null, List.of(), false, null, "usage-reader")),
                List.of(), true, false));
        assertEquals(CrewAccess.READ, created.tasks().getFirst().access());
        assertEquals(List.of("readUsage"), created.tasks().getFirst().tools());

        CrewTemplateService missing = new CrewTemplateService(store, service, catalog,
                TestSettings.of(SpecialistsConfig.Tier.DEFAULT), redactor(), null, Clock.systemUTC(),
                new ToolAccessRegistry(List.of(read("readFile"))));
        SpecialistProblem refused = assertThrows(SpecialistProblem.class,
                () -> missing.create(new CrewTemplateService.TemplateInput(
                        "usage-bad", "Usage", List.of(new CrewTemplateService.TaskInput("check", "Look.", null,
                                List.of(), null, List.of(), false, null, "usage-reader")),
                        List.of(), true, false)));
        assertTrue(refused.getMessage().contains("readUsage"), refused.getMessage());
    }

    @Test
    void inTurnRunnerRefusesARoleThatReadsToolsAndListShowsThem() {
        ShippedSpecialist role = new ShippedSpecialist("usage-reader", "Reads usage",
                "Call readUsage.", "Data and operations", null, true, List.of("readUsage"));
        SpecialistCatalog catalog = catalog(List.of(role));
        ChatModel unused = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                return ChatResponse.builder().aiMessage(AiMessage.from("should not run")).build();
            }
        };
        SpecialistRunner runner = new SpecialistRunner(catalog, executor, unused, unused, unused, unused, redactor(),
                TestSettings.of(SpecialistsConfig.Tier.DEFAULT));

        SpecialistProblem refused = assertThrows(SpecialistProblem.class,
                () -> runner.run(SpecialistRunner.Pattern.SEQUENCE, List.of("usage-reader"), "Last week."));
        assertEquals(409, refused.status());
        assertTrue(refused.getMessage().contains("startCrew"), refused.getMessage());

        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set("telegram:42", "telegram", "42");
        SpecialistTools tools = new SpecialistTools(catalog, runner, delivery, CrewFixtures.admin(),
                JsonMapper.builder().build());
        assertTrue(tools.listSpecialists().contains("tools: readUsage"), tools.listSpecialists());
    }

    @Test
    void viewShowsShippedToolsAndReturnsEmptyWhenShippedRolesAreOff() {
        ShippedSpecialist role = new ShippedSpecialist("usage-reader", "Reads usage",
                "Call readUsage.", "Data and operations", null, true, List.of("readUsage"));
        assertEquals(List.of("readUsage"), catalog(List.of(role)).views().getFirst().tools());
        SpecialistCatalog off = new SpecialistCatalog(state.resolve("off.json"), JsonMapper.builder().build(),
                TestSettings.of(SpecialistsConfig.Tier.DEFAULT).withShipped(false), redactor(),
                VALIDATORS.getValidator(), new ShippedSpecialists(List.of(role)));
        assertEquals(List.of(), off.toolsOf("usage-reader"));
    }

    private CrewService service(SpecialistCatalog catalog, ToolAccessRegistry toolAccess) {
        return new CrewService(settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20),
                new CrewStore(state.resolve("crews")), null, (conversation, prompt, origin) -> "ok",
                prompt -> "", executor, notices::add, event -> {
                }, reply -> {
                }, event -> {
                }, event -> {
                }, text -> text, Clock.systemUTC(), 0, timers, AgentMeters.disabled(),
                List.of(SpecialistsConfig.Tier.DEFAULT), CrewTracing.disabled(), null, null, AutonomyGate.OPEN, null,
                catalog, toolAccess);
    }

    private SpecialistCatalog catalog(List<ShippedSpecialist> roles) {
        return new SpecialistCatalog(state.resolve("specialists.json"), JsonMapper.builder().build(),
                TestSettings.of(SpecialistsConfig.Tier.DEFAULT), redactor(), VALIDATORS.getValidator(),
                new ShippedSpecialists(roles));
    }

    private static ToolAccessEntry read(String name) {
        return new ToolAccessEntry(name, AccessClass.READ, AccessSource.DECLARED, "pkg.Tool#" + name);
    }

    private static SecretRedactor redactor() {
        return new SecretRedactor(null) {
            @Override
            public String redact(String text) {
                return text;
            }
        };
    }
}
