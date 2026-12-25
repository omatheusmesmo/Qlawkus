package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

class CrewToolAvailabilityTest {

    private static final Map<String, AccessClass> CLASSES = Map.of("listEvents", AccessClass.READ,
            "writeNote", AccessClass.UPDATE, "runCommand", AccessClass.EXECUTE, "sendEmail", AccessClass.SEND,
            "deleteFile", AccessClass.DELETE);

    @TempDir
    Path state;

    private final CountDownLatch gate = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AgentDeliveryContext delivery = new AgentDeliveryContext();

    @AfterEach
    void release() {
        gate.countDown();
        CrewFixtures.await(() -> service.status(crewId).settled());
        executor.shutdownNow();
        delivery.clear();
    }

    @Test
    void aWorkerIsOfferedOnlyWhatItsCeilingAndListAllow() {
        CrewToolAvailability availability = start(List.of(
                new CrewTask("reader", "look"),
                new CrewTask("builder", "build", "execute", List.of("runCommand", "listEvents", "sendEmail"))));

        delivery.set(worker("reader"), null, null);
        assertTrue(availability.isOffered("listEvents"));
        assertFalse(availability.isOffered("writeNote"));
        assertFalse(availability.isOffered("runCommand"));
        assertFalse(availability.isOffered("sendEmail"));
        assertFalse(availability.isOffered("deleteFile"));

        delivery.set(worker("builder"), null, null);
        assertTrue(availability.isOffered("runCommand"));
        assertTrue(availability.isOffered("listEvents"));
        assertFalse(availability.isOffered("writeNote"), "not on the list");
        assertFalse(availability.isOffered("sendEmail"), "send is never granted by a ceiling");
    }

    @Test
    void aToolTheBuildNeverSawIsExecuteAndSoNeedsTheExecuteCeiling() {
        CrewToolAvailability availability = start(List.of(new CrewTask("reader", "look")));

        delivery.set(worker("reader"), null, null);
        assertFalse(availability.isOffered("someRemoteTool"));
    }

    @Test
    void theOwnersOwnConversationsAreNeverNarrowed() {
        CrewToolAvailability availability = start(List.of(new CrewTask("reader", "look")));

        delivery.set("telegram:42", "telegram", "42");
        for (String tool : CLASSES.keySet()) {
            assertTrue(availability.isOffered(tool), tool);
        }
        delivery.clear();
        assertTrue(availability.isOffered("runCommand"));
    }

    @Test
    void aWorkerWhoseBoardEntryIsGoneIsTreatedAsReadOnly() {
        CrewToolAvailability availability = start(List.of(new CrewTask("reader", "look")));

        delivery.set("qlawkus-crew-ffffffffffffffff-ghost", null, null);
        assertTrue(availability.isOffered("listEvents"));
        assertFalse(availability.isOffered("runCommand"));
    }

    private String crewId;
    private CrewService service;

    private String worker(String name) {
        return "qlawkus-crew-" + crewId + "-" + name;
    }

    private CrewToolAvailability start(List<CrewTask> tasks) {
        service = new CrewService(settings(true, 4, 4, Duration.ofMinutes(1), 4000, 20),
                new CrewStore(state.resolve("crews")), (conversation, prompt, origin) -> {
                    try {
                        gate.await();
                    } catch (InterruptedException stop) {
                        throw new IllegalStateException(stop);
                    }
                    return "x";
                }, executor, notice -> {
                }, text -> text, Clock.systemUTC());
        crewId = service.start("t", tasks, new CrewOrigin("telegram:42", "telegram", "42")).id();
        return new CrewToolAvailability(settings(true, 4, 4, Duration.ofMinutes(1), 4000, 20), service, delivery,
                tool -> CLASSES.getOrDefault(tool, AccessClass.EXECUTE));
    }
}
