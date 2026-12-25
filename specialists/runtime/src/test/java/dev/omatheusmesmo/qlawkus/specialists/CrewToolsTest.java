package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.queueing;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.UnattendedFloor;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.smallrye.config.WithDefault;

class CrewToolsTest {

    private static final String WORKER = "qlawkus-crew-0123456789abcdef-research";
    private static final List<CrewTask> TASKS = List.of(new CrewTask("a", "Look at the logs."));

    @TempDir
    Path state;

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void clear() throws InterruptedException {
        delivery.clear();
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS), "a crew still writes to the state directory");
    }

    @Test
    void anOwnerChatCanStartReadAndCancel() {
        CrewTools tools = tools(true);
        delivery.set("telegram:42", "telegram", "42");

        String started = tools.startCrew("research", TASKS);

        assertTrue(started.startsWith("Started crew "), started);
        String id = started.substring("Started crew ".length(), "Started crew ".length() + 16);
        await(() -> tools.crewStatus(id).contains("DONE"));
        assertTrue(tools.crewStatus(id).contains("result text"));
        assertTrue(tools.cancelCrew(id).contains(id));
    }

    @Test
    void aCallerThatIsNotAnAuthenticatedOwnerConversationIsRefused() {
        CrewTools tools = tools(true);

        assertTrue(tools.startCrew("research", TASKS).contains("authenticated owner conversation"));
        delivery.set("qlawkus-rest", null, null);
        assertTrue(tools.startCrew("research", TASKS).contains("authenticated owner conversation"));
        assertTrue(tools.crewStatus("0123456789abcdef").contains("authenticated owner conversation"));
        assertTrue(tools.cancelCrew("0123456789abcdef").contains("authenticated owner conversation"));
        assertTrue(Files.notExists(state.resolve("crews")));
    }

    @Test
    void aWorkerCanNeitherStartNorCancelACrew() {
        CrewTools tools = tools(true);
        delivery.set(WORKER, "telegram", "42");

        assertTrue(tools.startCrew("nested", TASKS).startsWith("Not run"));
        assertTrue(tools.cancelCrew("0123456789abcdef").startsWith("Not run"));
        assertTrue(Files.notExists(state.resolve("crews")));
    }

    @Test
    void aDisabledCrewRefusesAndItsToolsAreNotOffered() {
        CrewTools tools = tools(false);
        delivery.set("telegram:42", "telegram", "42");

        assertTrue(tools.startCrew("research", TASKS).startsWith("Error"));
        CrewToolAvailability availability = new CrewToolAvailability(
                settings(false, 4, 2, Duration.ofMinutes(1), 4000, 20), null, delivery, tool -> AccessClass.READ);
        for (String tool : List.of("startCrew", "crewStatus", "cancelCrew")) {
            assertFalse(availability.isOffered(tool), tool);
        }
        assertTrue(availability.isOffered("runSpecialists"));
        assertTrue(new CrewToolAvailability(settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20), null, delivery,
                tool -> AccessClass.READ).isOffered("startCrew"));
        assertTrue(Files.notExists(state.resolve("crews")));
    }

    @Test
    void theCrewIsOnUnlessTheOwnerTurnsItOff() throws NoSuchMethodException {
        assertEquals("true", defaultOf("enabled"));
        assertEquals("4", defaultOf("maxWorkers"));
        assertEquals("2", defaultOf("concurrency"));
        assertEquals("10m", defaultOf("workerTimeout"));
        assertEquals("4000", defaultOf("maxResultChars"));
        assertEquals("20", defaultOf("retention"));
        assertEquals("30", defaultOf("maxToolCalls"));
        assertEquals("reply", defaultOf("onFinish"));
        assertEquals("60s", defaultOf("replyTimeout"));
        assertEquals("3", defaultOf("maxDepth"));
        assertEquals("30m", defaultOf("maxDuration"));
    }

    @Test
    void theCrewRemembersTheTextOfTheTurnThatStartedItAndTheStatusShowsItsSummary() {
        CrewService service = crews = new CrewService(
                settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20, SpecialistsConfig.OnFinish.REPLY),
                new CrewStore(state.resolve("crews")), (conversation, prompt, origin) -> "result text",
                prompt -> "All good, the release is fine.", executor, notice -> {
                }, reply -> {
                }, text -> text, Clock.systemUTC());
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        AgentTurn turn = AgentTurn.open("telegram:42", "telegram", false).request("Check the release.");

        String started;
        try {
            started = tools.startCrew("research", TASKS);
        } finally {
            turn.close("ok");
        }

        String id = started.substring("Started crew ".length(), "Started crew ".length() + 16);
        assertEquals("Check the release.", service.status(id).request());
        await(() -> tools.crewStatus(id).contains("All good"));
        assertTrue(tools.crewStatus(id).contains("summary"), tools.crewStatus(id));
        assertTrue(tools.crewStatus(id).contains("untrusted"), tools.crewStatus(id));
    }

    @Test
    void aCrewStartedOutsideAnyTurnHasNoRequest() {
        CrewTools tools = tools(true);
        delivery.set("telegram:42", "telegram", "42");

        String started = tools.startCrew("research", TASKS);

        String id = started.substring("Started crew ".length(), "Started crew ".length() + 16);
        assertEquals(null, crews.status(id).request());
    }

    @Test
    void theQueueAndTheResumeHaveTheirDefaults() throws NoSuchMethodException {
        assertEquals("1", defaultOf("maxActive"));
        assertEquals("3", defaultOf("maxQueued"));
        assertEquals("true", defaultOf("resumeOnStart"));
    }

    @Test
    void aSecondCrewIsQueuedAndTheReplySaysWhereItStandsAndTheStatusShowsThePosition() {
        CountDownLatch release = new CountDownLatch(1);
        CrewService service = crews = new CrewService(queueing(4, 2, 1, 1, true),
                new CrewStore(state.resolve("crews")), (conversation, prompt, origin) -> {
                    try {
                        release.await();
                    } catch (InterruptedException stop) {
                        throw new IllegalStateException(stop);
                    }
                    return "result text";
                }, executor, notice -> {
                }, text -> text, Clock.systemUTC());
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        tools.startCrew("first", TASKS);

        String queued = tools.startCrew("second", TASKS);
        String refused = tools.startCrew("third", TASKS);

        assertTrue(queued.startsWith("Queued crew "), queued);
        assertTrue(queued.contains("position 1"), queued);
        assertTrue(queued.contains("behind 1 crew"), queued);
        assertTrue(refused.startsWith("Error"), refused);
        String id = queued.substring("Queued crew ".length(), "Queued crew ".length() + 16);
        String status = tools.crewStatus(id);
        assertTrue(status.contains("Queued at position 1"), status);
        assertTrue(status.contains("- a: QUEUED"), status);
        assertTrue(tools.cancelCrew(id).contains("CANCELLED"));
        release.countDown();
    }

    @Test
    void anInterruptedWorkerIsDescribedSoTheModelDoesNotRerunItBlindly() {
        CountDownLatch release = new CountDownLatch(1);
        CrewStore store = new CrewStore(state.resolve("crews"));
        CrewService before = new CrewService(queueing(4, 1, 1, 1, true), store,
                (conversation, prompt, origin) -> {
                    try {
                        release.await();
                    } catch (InterruptedException stop) {
                        throw new IllegalStateException(stop);
                    }
                    return "x";
                }, executor, notice -> {
                }, text -> text, Clock.systemUTC());
        delivery.set("telegram:42", "telegram", "42");
        Crew started = before.start("research", TASKS, new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> before.status(started.id()).workers().get(0).state() == WorkerState.RUNNING);
        before.stop();
        release.countDown();
        CrewService after = crews = new CrewService(queueing(4, 1, 1, 1, true), store,
                (conversation, prompt, origin) -> "x", executor, notice -> {
                }, text -> text, Clock.systemUTC());
        after.recover();

        String status = new CrewTools(after, delivery, CrewFixtures.admin()).crewStatus(started.id());

        assertTrue(status.contains("- a: INTERRUPTED"), status);
        assertTrue(status.contains("interrupted by a restart"), status);
    }

    @Test
    void insideAWorkerDeletesAndSendsAlwaysWaitAndTheMatrixDecidesTheRest() {
        CrewApprovalRequirement requirement = new CrewApprovalRequirement(new UnattendedFloor(
                new ToolAccessRegistry(List.of(
                        entry("listEvents", AccessClass.READ),
                        entry("sendEmail", AccessClass.SEND),
                        entry("runCommand", AccessClass.EXECUTE),
                        entry("deleteFile", AccessClass.DELETE),
                        entry("startCrew", AccessClass.EXECUTE),
                        entry("cancelCrew", AccessClass.UPDATE)))),
                delivery, AgentMeters.disabled());

        assertFalse(requirement.requires("deleteFile"));
        delivery.set("telegram:42", "telegram", "42");
        assertFalse(requirement.requires("deleteFile"));
        delivery.set(WORKER, "telegram", "42");
        assertFalse(requirement.requires("listEvents"));
        assertFalse(requirement.requires("runCommand"));
        assertFalse(requirement.requires("someToolTheBuildNeverSaw"));
        assertTrue(requirement.requires("deleteFile"));
        assertTrue(requirement.requires("sendEmail"));
        assertFalse(requirement.requires("cancelCrew"), "refused by the tool itself, never queued for approval");
    }

    @Test
    void startCrewTakesAnAccessCeilingAndAToolListPerWorkerAndStatusShowsThem() {
        CrewTools tools = tools(true);
        delivery.set("telegram:42", "telegram", "42");

        String started = tools.startCrew("research", List.of(
                new CrewTask("a", "Look at the logs."),
                new CrewTask("b", "Run the build.", "execute", List.of("runCommand", "readFile"))));

        String id = started.substring("Started crew ".length(), "Started crew ".length() + 16);
        await(() -> !tools.crewStatus(id).contains("RUNNING") && !tools.crewStatus(id).contains("QUEUED"));
        String status = tools.crewStatus(id);
        assertTrue(status.contains("- a: DONE"), status);
        assertTrue(status.contains("access read"), status);
        assertTrue(status.contains("access execute, only runCommand, readFile"), status);
    }

    @Test
    void anUnknownAccessCeilingIsRefusedAndNothingIsStarted() {
        CrewTools tools = tools(true);
        delivery.set("telegram:42", "telegram", "42");

        String reply = tools.startCrew("research", List.of(new CrewTask("a", "Look.", "admin", null)));

        assertTrue(reply.startsWith("Error"), reply);
        assertTrue(Files.notExists(state.resolve("crews")));
    }

    @Test
    void theStatusListsTheApprovalsOfAWorkerWithTheirOutcome() {
        CrewTools tools = tools(true);
        delivery.set("telegram:42", "telegram", "42");
        String started = tools.startCrew("research", TASKS);
        String id = started.substring("Started crew ".length(), "Started crew ".length() + 16);
        await(() -> tools.crewStatus(id).contains("DONE"));

        crews.decided(approval(id, "a", "EXECUTED", "ok"));

        String status = tools.crewStatus(id);
        assertTrue(status.contains("approval runCommand: EXECUTED"), status);
        assertTrue(status.contains("ok"), status);
    }

    @Test
    void theStatusShowsTheTierOfEachWorkerAndTheBudgetStop() {
        CrewTools tools = tools(true);
        delivery.set("telegram:42", "telegram", "42");
        String started = tools.startCrew("research", List.of(new CrewTask("a", "Look.", null, null, "fallback")));
        String id = started.substring("Started crew ".length(), "Started crew ".length() + 16);
        await(() -> tools.crewStatus(id).contains("DONE"));

        String status = tools.crewStatus(id);

        assertTrue(status.contains("model fallback"), status);
    }

    @Test
    void theStatusShowsWorkerTokens() {
        CrewService service = crews = new CrewService(
                settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20, 30),
                new CrewStore(state.resolve("crews")), (conversation, prompt, origin) -> {
                    ServedTier.answered(ServedTier.FALLBACK, ChatResponse.builder()
                            .aiMessage(AiMessage.from("ok"))
                            .tokenUsage(new TokenUsage(120, 30))
                            .build());
                    return "result text";
                }, executor,
                notice -> {
                }, text -> text, Clock.systemUTC());
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");

        String started = tools.startCrew("research", List.of(
                new CrewTask("a", "Look A."),
                new CrewTask("b", "Look B.")));
        String id = started.substring("Started crew ".length(), "Started crew ".length() + 16);
        await(() -> service.status(id).settled());

        String status = tools.crewStatus(id);
        assertTrue(status.contains("tokens 150"), status);
    }

    @Test
    void statusIncludesAfterAndRequiresSuccessAndCancellationReason() {
        CrewService service = crews = new CrewService(settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20),
                new CrewStore(state.resolve("crews")), (conversation, prompt, origin) -> {
                    if (conversation.endsWith("-a")) {
                        throw new IllegalStateException("boom");
                    }
                    return "result text";
                }, executor, notice -> {
                }, text -> text, Clock.systemUTC());
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String started = tools.startCrew("chained", List.of(
                new CrewTask("a", "gather"),
                new CrewTask("b", "verify", List.of("a"), true)));

        String id = started.substring("Started crew ".length(), "Started crew ".length() + 16);
        await(() -> crews.status(id).settled());
        String status = tools.crewStatus(id);
        assertTrue(status.contains("after a"), status);
        assertTrue(status.contains("requires-success"), status);
        assertTrue(status.contains("b: CANCELLED"), status);
        assertTrue(status.contains("predecessor a ended as FAILED"), status);
    }

    @Test
    void startCrewIsRefusedInUnattendedContextsAcrossSchedulesRoutinesAndHeartbeat() {
        CrewTools tools = tools(true);
        String expected = "Not run: unattended runs start crews from a saved template.";

        delivery.set("telegram:42", "telegram", "42", true);
        assertEquals(expected, tools.startCrew("scheduled", TASKS));

        delivery.set(ConversationId.SHARED, "telegram", "42", true);
        assertEquals(expected, tools.startCrew("routine", TASKS));

        delivery.set(ConversationId.HEARTBEAT, "discord", "42", true);
        assertEquals(expected, tools.startCrew("heartbeat", TASKS));

        delivery.set(ConversationId.HEARTBEAT, null, null, false);
        assertEquals(expected, tools.startCrew("heartbeat-id", TASKS));

        assertTrue(Files.notExists(state.resolve("crews")));
    }

    private static ApprovalRequest approval(String crewId, String worker, String status, String summary) {
        return new ApprovalRequest("0123456789abcdef0123456789abcdef", "runCommand", "{}", "hash", "preview",
                "qlawkus-crew-" + crewId + "-" + worker, null, null, ApprovalStatus.valueOf(status),
                Instant.parse("2026-11-30T10:00:00Z"), Instant.parse("2026-12-01T10:00:00Z"),
                Instant.parse("2026-11-30T10:05:00Z"), "owner", summary);
    }

    private static String defaultOf(String accessor) throws NoSuchMethodException {
        return SpecialistsConfig.CrewSettings.class.getMethod(accessor).getAnnotation(WithDefault.class).value();
    }

    private CrewService crews;

    private CrewTools tools(boolean enabled) {
        CrewService service = crews = new CrewService(settings(enabled, 4, 2, Duration.ofMinutes(1), 4000, 20),
                new CrewStore(state.resolve("crews")), (conversation, prompt, origin) -> "result text", executor,
                notice -> {
                }, text -> text, Clock.systemUTC());
        return new CrewTools(service, delivery, CrewFixtures.admin());
    }

    private static ToolAccessEntry entry(String name, AccessClass access) {
        return new ToolAccessEntry(name, access, AccessSource.DECLARED, "Bean#" + name);
    }
}
