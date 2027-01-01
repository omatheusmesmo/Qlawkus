package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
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

import dev.omatheusmesmo.qlawkus.agent.Principals;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.ModelScope;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.json.JsonMapper;

class CrewRoleTest {

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
    private static final CrewOrigin ORIGIN = new CrewOrigin("telegram:42", "telegram", "42");
    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @TempDir
    Path state;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor();
    private final List<MessageCardReadyEvent> notices = new CopyOnWriteArrayList<>();
    private final Map<String, String> prompts = new ConcurrentHashMap<>();
    private final Map<String, String> tiers = new ConcurrentHashMap<>();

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
    void roleInstructionsReachPromptWithoutMutatingBriefAndRoleTierAppliesWhenTaskNamesNone() {
        SpecialistCatalog catalog = catalog(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK);
        catalog.create(new SpecialistDefinition("security-check", "Look for hardcoded secrets only.",
                SpecialistsConfig.Tier.FALLBACK, true));
        CrewService service = service(catalog, List.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK));

        CrewTask task = new CrewTask("scan", "Check app config.", "read", null, null, null, false, null, null,
                "security-check");
        Crew started = service.start("Audit", List.of(task), ORIGIN);
        await(() -> service.status(started.id()).settled());

        CrewWorker worker = service.status(started.id()).workers().getFirst();
        assertEquals(WorkerState.DONE, worker.state());
        assertEquals("security-check", worker.specialist());
        assertEquals("Check app config.", worker.brief());
        assertFalse(worker.brief().contains("Look for hardcoded secrets only."));
        assertEquals(SpecialistsConfig.Tier.FALLBACK, worker.model());
        String prompt = prompts.values().iterator().next();
        assertTrue(prompt.contains("Look for hardcoded secrets only."), prompt);
        assertTrue(prompt.contains("Check app config."), prompt);
        assertEquals(ServedTier.FALLBACK, tiers.values().iterator().next());
    }

    @Test
    void explicitTaskTierOverridesRoleTierAndStillChecksPermittedTiers() {
        SpecialistCatalog catalog = catalog(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK);
        catalog.create(new SpecialistDefinition("reviewer", "Check clarity.", SpecialistsConfig.Tier.FALLBACK, true));
        CrewService service = service(catalog, List.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK));

        CrewTask task = new CrewTask("review", "Check notes.", "read", null, "default", null, false, null, null,
                "reviewer");
        Crew started = service.start("Review", List.of(task), ORIGIN);
        await(() -> service.status(started.id()).settled());

        CrewWorker worker = service.status(started.id()).workers().getFirst();
        assertEquals(SpecialistsConfig.Tier.DEFAULT, worker.model());
        assertEquals("default", tiers.values().iterator().next());
    }

    @Test
    void unknownOrDisabledRoleIsRefusedAtPlanTimeBeforeStoringCrew() {
        SpecialistCatalog catalog = catalog(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK);
        catalog.create(new SpecialistDefinition("off-role", "Do not run.", SpecialistsConfig.Tier.DEFAULT, false));
        CrewService service = service(catalog, List.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK));

        CrewTask unknown = new CrewTask("a", "Check.", null, null, null, null, false, null, null, "missing-role");
        CrewTask disabled = new CrewTask("b", "Check.", null, null, null, null, false, null, null, "off-role");

        assertEquals(409, assertThrows(SpecialistProblem.class,
                () -> service.start("Unknown", List.of(unknown), ORIGIN)).status());
        assertEquals(409, assertThrows(SpecialistProblem.class,
                () -> service.start("Disabled", List.of(disabled), ORIGIN)).status());
        assertTrue(service.list().isEmpty());
    }

    @Test
    void roleWithRestrictedTierIsRefusedWhenTaskNamesNoTier() {
        SpecialistCatalog catalog = catalog(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK,
                SpecialistsConfig.Tier.PRIMARY);
        catalog.create(new SpecialistDefinition("expensive", "Deep audit.", SpecialistsConfig.Tier.PRIMARY, true));
        CrewService service = service(catalog, List.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK));

        CrewTask task = new CrewTask("a", "Check.", null, null, null, null, false, null, null, "expensive");
        SpecialistProblem problem = assertThrows(SpecialistProblem.class,
                () -> service.start("Restricted", List.of(task), ORIGIN));

        assertEquals(400, problem.status());
        assertTrue(problem.getMessage().contains("primary"), problem.getMessage());
        assertTrue(service.list().isEmpty());
    }

    @Test
    void roleWithOnlyPermittedFallbackTierWorksWhenDefaultIsNotPermitted() {
        SpecialistCatalog catalog = catalog(SpecialistsConfig.Tier.FALLBACK);
        catalog.create(new SpecialistDefinition("local-only", "Use local model.", SpecialistsConfig.Tier.FALLBACK, true));
        CrewService service = service(catalog, List.of(SpecialistsConfig.Tier.FALLBACK));

        CrewTask task = new CrewTask("a", "Check.", null, null, null, null, false, null, null, "local-only");
        Crew started = service.start("Local", List.of(task), ORIGIN);
        await(() -> service.status(started.id()).settled());

        CrewWorker worker = service.status(started.id()).workers().getFirst();
        assertEquals(WorkerState.DONE, worker.state());
        assertEquals(SpecialistsConfig.Tier.FALLBACK, worker.model());
    }

    @Test
    void roleRemovedBeforeDispatchFailsOnlyThatWorkerWithPlainText() {
        SpecialistCatalog catalog = catalog(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK);
        catalog.create(new SpecialistDefinition("vanishing", "Temporary instructions.",
                SpecialistsConfig.Tier.DEFAULT, true));
        CrewStore store = store();
        CrewService service = new CrewService(settings(true, 4, 1, Duration.ofMinutes(1), 4000, 20), store, null,
                (conversation, prompt, origin) -> {
                    if (conversation.endsWith("-first")) {
                        catalog.delete("vanishing");
                        return "first done";
                    }
                    return "should not run";
                },
                prompt -> "", executor, notices::add, event -> {
                }, reply -> {
                }, event -> {
                }, event -> {
                }, text -> text, Clock.systemUTC(), 0, timers, AgentMeters.disabled(),
                List.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK),
                CrewTracing.disabled(), null, null, AutonomyGate.OPEN, null, catalog);

        CrewTask first = new CrewTask("first", "Go first.");
        CrewTask second = new CrewTask("second", "Wait for first.", null, null, null, List.of("first"), false, null,
                null, "vanishing");
        Crew started = service.start("Partial", List.of(first, second), ORIGIN);

        await(() -> store.find(started.id()).map(Crew::settled).orElse(false));
        Crew settled = store.find(started.id()).orElseThrow();
        CrewWorker firstWorker = settled.workers().get(0);
        CrewWorker secondWorker = settled.workers().get(1);
        assertEquals(WorkerState.DONE, firstWorker.state());
        assertEquals("first done", firstWorker.result());
        assertEquals(WorkerState.FAILED, secondWorker.state());
        assertTrue(secondWorker.error() != null && secondWorker.error().contains("vanishing"),
                String.valueOf(secondWorker.error()));
        assertTrue(secondWorker.error().contains("no longer available"), secondWorker.error());
    }

    @Test
    void storeRoundTripsSpecialistAndLoadsLegacyBoardWithoutIt() throws Exception {
        CrewStore store = store();
        CrewWorker plain = CrewWorker.queued("plain", "Plain brief", CrewGrant.READ_ONLY,
                SpecialistsConfig.Tier.DEFAULT, T0);
        CrewWorker withRole = CrewWorker.queued("roled", "Role brief", CrewGrant.READ_ONLY,
                SpecialistsConfig.Tier.FALLBACK, T0).withSpecialist("reviewer");
        store.save(new Crew("0123456789abcdfb", "roles", Principals.OWNER, T0, ORIGIN, false,
                List.of(plain, withRole), 0, null, null));

        List<CrewWorker> loaded = store.find("0123456789abcdfb").orElseThrow().workers();
        assertNull(loaded.get(0).specialist());
        assertEquals("reviewer", loaded.get(1).specialist());
        assertFalse(Files.readString(state.resolve("crews").resolve("0123456789abcdfb.json"))
                .contains("\"specialist\":null"));
    }

    @Test
    void templateRoundTripsSpecialistAndKeepsDigestWithoutOne() throws Exception {
        Path file = state.resolve("crew-templates.json");
        CrewTemplateStore templateStore = new CrewTemplateStore(file, JsonMapper.builder().build());
        CrewTemplateTask plain = new CrewTemplateTask("audit", "Audit logs.", CrewAccess.READ, List.of(),
                SpecialistsConfig.Tier.DEFAULT, List.of(), false);
        CrewTemplateTask roled = new CrewTemplateTask("review", "Review diff.", CrewAccess.READ, List.of(),
                SpecialistsConfig.Tier.FALLBACK, List.of(), false, null, "reviewer");
        templateStore.saveAll(List.of(new CrewTemplate("role-tpl", "Role Template", List.of(plain, roled),
                List.of(), true, T0, T0, T0)));

        CrewTemplate loaded = templateStore.find("role-tpl").orElseThrow();
        assertNull(loaded.tasks().get(0).specialist());
        assertEquals("reviewer", loaded.tasks().get(1).specialist());
        assertEquals("reviewer", loaded.tasks().get(1).toCrewTask().specialist());
        assertFalse(Files.readString(file).contains("\"specialist\":null"));
    }

    @Test
    void templateServiceResolvesRoleTierAndRefusesUnknownOrDisabledRole() {
        SpecialistCatalog catalog = catalog(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK);
        catalog.create(new SpecialistDefinition("auditor", "Audit changes.", SpecialistsConfig.Tier.FALLBACK, true));
        catalog.create(new SpecialistDefinition("disabled-role", "Do not use.", SpecialistsConfig.Tier.DEFAULT, false));
        CrewService service = service(catalog, List.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK));
        CrewTemplateStore templateStore = new CrewTemplateStore(state.resolve("crew-templates.json"),
                JsonMapper.builder().build());
        CrewTemplateService templates = new CrewTemplateService(templateStore, service, catalog,
                TestSettings.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK), redactor(), null,
                Clock.systemUTC());

        CrewTemplate created = templates.create(new CrewTemplateService.TemplateInput(
                "audit-tpl", "Audit", List.of(new CrewTemplateService.TaskInput("scan", "Check diff.", "read",
                        List.of(), null, List.of(), false, null, "auditor")),
                List.of(), true, false));
        assertEquals("auditor", created.tasks().getFirst().specialist());
        assertEquals(SpecialistsConfig.Tier.FALLBACK, created.tasks().getFirst().model());

        assertEquals(409, assertThrows(SpecialistProblem.class, () -> templates.create(
                new CrewTemplateService.TemplateInput("bad-tpl", "Bad",
                        List.of(new CrewTemplateService.TaskInput("scan", "Check diff.", "read", List.of(), null,
                                List.of(), false, null, "disabled-role")),
                        List.of(), true, false)))
                .status());
        assertEquals(409, assertThrows(SpecialistProblem.class, () -> templates.create(
                new CrewTemplateService.TemplateInput("missing-tpl", "Missing",
                        List.of(new CrewTemplateService.TaskInput("scan", "Check diff.", "read", List.of(), null,
                                List.of(), false, null, "does-not-exist")),
                        List.of(), true, false)))
                .status());
    }

    private CrewService service(SpecialistCatalog catalog, List<SpecialistsConfig.Tier> permitted) {
        return new CrewService(settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20), store(), null,
                (conversation, prompt, origin) -> {
                    prompts.put(conversation, prompt);
                    tiers.put(conversation, ModelScope.pinnedTier().orElse("default"));
                    return "ok";
                },
                prompt -> "", executor, notices::add, event -> {
                }, reply -> {
                }, event -> {
                }, event -> {
                }, text -> text, Clock.systemUTC(), 0, timers, AgentMeters.disabled(), permitted,
                CrewTracing.disabled(), null, null, AutonomyGate.OPEN, null, catalog);
    }

    private CrewStore store() {
        return new CrewStore(state.resolve("crews"));
    }

    private SpecialistCatalog catalog(SpecialistsConfig.Tier... permitted) {
        return new SpecialistCatalog(state.resolve("specialists.json"), JsonMapper.builder().build(),
                TestSettings.of(permitted), redactor(), VALIDATORS.getValidator(), new ShippedSpecialists(List.of()));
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
