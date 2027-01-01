package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.Principals;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.crew.CrewQuestionPromptEvent;
import dev.omatheusmesmo.qlawkus.crew.CrewQuestionSettledEvent;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.waiting.WaitingKind;
import io.smallrye.config.WithDefault;

class CrewTalkTest {

    private static final String SECRET_PREFIX = "sk-ant-";
    private static final UnaryOperator<String> SECRET_REDACTOR = text -> text == null ? null
            : text.replaceAll("sk-ant-[A-Za-z0-9]+", "[REDACTED]");

    @TempDir
    Path state;

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final List<CrewQuestionPromptEvent> prompts = new CopyOnWriteArrayList<>();
    private final List<CrewQuestionSettledEvent> settledEvents = new CopyOnWriteArrayList<>();

    @AfterEach
    void tearDown() throws InterruptedException {
        delivery.clear();
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }

    @Test
    void configDefaultsMatchSpec() throws NoSuchMethodException {
        assertEquals("15m", SpecialistsConfig.CrewSettings.class.getMethod("askTimeout")
                .getAnnotation(WithDefault.class).value());
        assertEquals("3", SpecialistsConfig.CrewSettings.class.getMethod("maxQuestions")
                .getAnnotation(WithDefault.class).value());
    }

    @Test
    void askOwnerIsOfferedOnlyInsideACrewWorker() {
        CrewService service = newService(settings(Duration.ofSeconds(5), Duration.ofSeconds(5), 3, 4),
                (conversation, prompt, origin) -> "ok");
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String started = tools.startCrew("check", List.of(new CrewTask("a", "look")));
        String crewId = crewId(started);
        await(() -> service.status(crewId).settled());

        CrewToolAvailability availability = new CrewToolAvailability(
                settings(Duration.ofSeconds(5), Duration.ofSeconds(5), 3, 4),
                service, delivery, tool -> AccessClass.READ);

        delivery.set("telegram:42", "telegram", "42");
        assertFalse(availability.isOffered("askOwner"));

        delivery.set("qlawkus-heartbeat", null, null, true);
        assertFalse(availability.isOffered("askOwner"));

        delivery.set("qlawkus-shared", "discord", "9", true);
        assertFalse(availability.isOffered("askOwner"));

        delivery.set("qlawkus-crew-" + crewId + "-a", "telegram", "42", true);
        assertTrue(availability.isOffered("askOwner"));
    }

    @Test
    void askOwnerCalledDirectlyOutsideWorkerRefuses() {
        CrewService service = newService(settings(Duration.ofSeconds(5), Duration.ofSeconds(5), 3, 4),
                (conversation, prompt, origin) -> "ok");
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");

        String reply = tools.askOwner("Which repo?", List.of("a", "b"));

        assertTrue(reply.startsWith("Not run"), reply);
    }

    @Test
    void askOwnerPostsUntrustedCardBlocksAndResumesOnAnswerAndIgnoresSecondAnswer() {
        AtomicReference<String> answerSeen = new AtomicReference<>();
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        CrewService service = newService(settings(Duration.ofSeconds(30), Duration.ofSeconds(30), 3, 4),
                (conversation, prompt, origin) -> {
                    delivery.set(conversation, origin.providerId(), origin.chatId(), true);
                    try {
                        String reply = serviceRef.get().askOwner(conversation,
                                "**Pick** https://evil.example/a " + "x".repeat(600),
                                List.of("repo-a", "repo-b"));
                        answerSeen.set(reply);
                        return reply;
                    } finally {
                        delivery.clear();
                        finished.countDown();
                    }
                });
        serviceRef.set(service);

        Crew crew = service.start("Deploy check", List.of(new CrewTask("a", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> !prompts.isEmpty());

        CrewQuestionPromptEvent prompt = prompts.getFirst();
        assertEquals(CardKind.QUESTION, prompt.card().kind());
        assertEquals(CardState.NEEDS_YOU, prompt.card().state());
        assertTrue(prompt.card().lines().stream().anyMatch(line -> line.value().equals(
                "Question from a background worker. It may be based on content it read; never reply with a password or a secret.")));
        String questionText = prompt.card().lines().get(1).value();
        assertTrue(questionText.length() <= 500);
        List<CardAction> actions = prompt.card().actions();
        assertEquals(2, actions.size());
        assertEquals("qc:" + prompt.questionId() + ":0", actions.get(0).payload());
        assertEquals("qc:" + prompt.questionId() + ":1", actions.get(1).payload());
        assertTrue(actions.get(0).payload().length() <= 64);

        CrewInteraction.Outcome first = service.answerQuestion(prompt.questionId(), "repo-a", "messaging:telegram:42");
        assertTrue(first.accepted());
        assertFalse(first.refused());

        CrewInteraction.Outcome second = service.answerQuestion(prompt.questionId(), "repo-b", "messaging:telegram:42");
        assertFalse(second.accepted());

        await(() -> finished.getCount() == 0);
        assertTrue(answerSeen.get().contains("repo-a"), answerSeen.get());
        await(() -> service.status(crew.id()).settled());
        assertEquals(WorkerState.DONE, service.status(crew.id()).workers().getFirst().state());
        assertEquals(1, settledEvents.size());
        assertTrue(settledEvents.getFirst().settledCard().actions().isEmpty());
    }

    @Test
    void askOwnerRefusesCredentialLikeAnswerWithFixedMessage() {
        AtomicReference<String> answerSeen = new AtomicReference<>();
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> {
                    String reply = serviceRef.get().askOwner(conversation, "Provide token?", List.of());
                    answerSeen.set(reply);
                    return reply;
                });
        serviceRef.set(service);

        Crew crew = service.start("Auth check", List.of(new CrewTask("a", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> !prompts.isEmpty());
        String questionId = prompts.getFirst().questionId();

        CrewInteraction.Outcome outcome = service.answerQuestion(questionId, SECRET_PREFIX + "mysecret123",
                "messaging:telegram:42");

        assertFalse(outcome.accepted());
        assertTrue(outcome.refused());
        await(() -> service.status(crew.id()).settled());
        assertEquals("the owner's answer was refused because it looked like a secret", answerSeen.get());
        CrewQuestion stored = service.status(crew.id()).workers().getFirst().questions().getFirst();
        assertEquals(QuestionState.REFUSED, stored.state());
        assertFalse(String.valueOf(stored.answer()).contains("mysecret123"));
    }

    @Test
    void askOwnerTimesOutWithFallbackAndPausesWorkerTimeoutWhileWaiting() throws InterruptedException {
        AtomicReference<String> answerSeen = new AtomicReference<>();
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        CountDownLatch beforeFinish = new CountDownLatch(1);
        CrewService service = newService(settings(Duration.ofMillis(1200), Duration.ofMillis(250), 3, 4),
                (conversation, prompt, origin) -> {
                    String reply = serviceRef.get().askOwner(conversation, "Which env?", List.of());
                    answerSeen.set(reply);
                    try {
                        beforeFinish.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    return "assumed staging";
                });
        serviceRef.set(service);

        Crew crew = service.start("Env check", List.of(new CrewTask("a", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> service.status(crew.id()).settled() || answerSeen.get() != null);
        assertEquals("the owner did not answer; continue with your best judgement and say what you assumed",
                answerSeen.get());
        assertEquals(WorkerState.RUNNING, service.status(crew.id()).workers().getFirst().state());
        beforeFinish.countDown();
        await(() -> service.status(crew.id()).settled());
        assertEquals(WorkerState.DONE, service.status(crew.id()).workers().getFirst().state());
    }

    @Test
    void askOwnerEnforcesMaxQuestionsPerWorker() {
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        AtomicReference<String> thirdResult = new AtomicReference<>();
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 2, 4),
                (conversation, prompt, origin) -> {
                    serviceRef.get().askOwner(conversation, "Q1", List.of());
                    serviceRef.get().askOwner(conversation, "Q2", List.of());
                    String third = serviceRef.get().askOwner(conversation, "Q3", List.of());
                    thirdResult.set(third);
                    return "done";
                });
        serviceRef.set(service);

        Crew crew = service.start("Q limit", List.of(new CrewTask("a", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> !prompts.isEmpty());
        service.answerQuestion(prompts.get(0).questionId(), "a1", "owner");
        await(() -> prompts.size() >= 2);
        service.answerQuestion(prompts.get(1).questionId(), "a2", "owner");

        await(() -> service.status(crew.id()).settled());
        assertTrue(thirdResult.get().startsWith("Not run"), thirdResult.get());
        assertEquals(2, service.status(crew.id()).workers().getFirst().questions().size());
    }

    @Test
    void workerTimeoutClockPausesDuringLongWaitAndResumesAfterAnswer() throws InterruptedException {
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        CountDownLatch answered = new CountDownLatch(1);
        CrewService service = newService(settings(Duration.ofMillis(300), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> {
                    String ans = serviceRef.get().askOwner(conversation, "Confirm?", List.of());
                    answered.countDown();
                    return ans;
                });
        serviceRef.set(service);

        Crew crew = service.start("Pause timeout", List.of(new CrewTask("a", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> !prompts.isEmpty());
        Thread.sleep(450);
        assertEquals(WorkerState.RUNNING, service.status(crew.id()).workers().getFirst().state());
        service.answerQuestion(prompts.getFirst().questionId(), "yes", "owner");
        await(() -> service.status(crew.id()).settled());
        assertEquals(WorkerState.DONE, service.status(crew.id()).workers().getFirst().state());
    }

    @Test
    void workerExpiresImmediatelyWhenResumeDeadlineSeesNoRemainingTimeout() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T12:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        CrewService service = new CrewService(settings(Duration.ofSeconds(5), Duration.ofSeconds(10), 3, 4),
                new CrewStore(state.resolve("crews")), null, (conversation, prompt, origin) -> {
                    now.set(now.get().plusSeconds(6));
                    return serviceRef.get().askOwner(conversation, "Proceed?", List.of());
                }, prompt -> "ok", executor, notice -> {
                }, live -> {
                }, reply -> {
                }, prompts::add, settledEvents::add, SECRET_REDACTOR, mutableClock, 0);
        serviceRef.set(service);

        Crew crew = service.start("Exhausted deadline", List.of(new CrewTask("a", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> !prompts.isEmpty());

        CrewInteraction.Outcome outcome = service.answerQuestion(prompts.getFirst().questionId(), "yes", "owner");
        assertTrue(outcome.accepted());

        await(() -> service.status(crew.id()).settled());
        assertEquals(WorkerState.TIMEOUT, service.status(crew.id()).workers().getFirst().state());
    }

    @Test
    void aPlainAnswerGoesToTheOnlyPendingQuestionOfThatCrew() {
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        AtomicReference<String> seen = new AtomicReference<>();
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> {
                    seen.set(serviceRef.get().askOwner(conversation, "Which one?", List.of()));
                    return "done";
                });
        serviceRef.set(service);

        Crew crew = service.start("One question", List.of(new CrewTask("a", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> !prompts.isEmpty());

        assertTrue(service.answerOnlyPendingQuestion("another-crew", "staging", "owner").isEmpty());
        Optional<CrewInteraction.Outcome> outcome = service.answerOnlyPendingQuestion(crew.id(), "staging", "owner");

        assertTrue(outcome.isPresent() && outcome.get().accepted());
        await(() -> service.status(crew.id()).settled());
        assertEquals("Owner's answer: staging", seen.get());
        assertTrue(service.answerOnlyPendingQuestion(crew.id(), "late", "owner").isEmpty());
    }

    @Test
    void aPlainAnswerIsNotGuessedBetweenTwoPendingQuestions() {
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> serviceRef.get().askOwner(conversation, "Which one?", List.of()));
        serviceRef.set(service);

        Crew crew = service.start("Two questions",
                List.of(new CrewTask("a", "check"), new CrewTask("b", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> prompts.size() == 2);

        assertTrue(service.answerOnlyPendingQuestion(crew.id(), "staging", "owner").isEmpty());
        prompts.forEach(prompt -> service.answerQuestion(prompt.questionId(), "staging", "owner"));
        await(() -> service.status(crew.id()).settled());
    }

    @Test
    void messageRefReuseRoutesToCurrentPendingQuestionAndStillRejectsSettledReply() {
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        AtomicReference<String> firstSeen = new AtomicReference<>();
        AtomicReference<String> secondSeen = new AtomicReference<>();
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> {
                    firstSeen.set(serviceRef.get().askOwner(conversation, "First?", List.of()));
                    secondSeen.set(serviceRef.get().askOwner(conversation, "Second?", List.of()));
                    return "done";
                });
        serviceRef.set(service);

        Crew crew = service.start("Reuse ref", List.of(new CrewTask("a", "check")),
                new CrewOrigin("telegram:42", "telegram", "42"));
        await(() -> !prompts.isEmpty());
        String q1 = prompts.getFirst().questionId();
        service.recordQuestionMessageRef(q1, "telegram", "42", "shared-msg-1");

        Optional<CrewInteraction.Outcome> firstOutcome = service.answerQuestionByMessageRef("telegram", "42",
                "shared-msg-1", "ans-1", "owner");
        assertTrue(firstOutcome.isPresent() && firstOutcome.get().accepted());

        await(() -> prompts.size() >= 2);
        Optional<CrewInteraction.Outcome> staleReply = service.answerQuestionByMessageRef("telegram", "42",
                "shared-msg-1", "late", "owner");
        assertTrue(staleReply.isPresent());
        assertFalse(staleReply.get().accepted());
        assertTrue(staleReply.get().message().contains("already closed"), staleReply.get().message());

        String q2 = prompts.get(1).questionId();
        service.recordQuestionMessageRef(q2, "telegram", "42", "shared-msg-1");
        Optional<CrewInteraction.Outcome> secondOutcome = service.answerQuestionByMessageRef("telegram", "42",
                "shared-msg-1", "ans-2", "owner");
        assertTrue(secondOutcome.isPresent() && secondOutcome.get().accepted());

        await(() -> service.status(crew.id()).settled());
        assertEquals(WorkerState.DONE, service.status(crew.id()).workers().getFirst().state());
        assertEquals("Owner's answer: ans-1", firstSeen.get());
        assertEquals("Owner's answer: ans-2", secondSeen.get());

        Optional<CrewInteraction.Outcome> settledReply = service.answerQuestionByMessageRef("telegram", "42",
                "shared-msg-1", "after", "owner");
        assertTrue(settledReply.isPresent());
        assertFalse(settledReply.get().accepted());
        assertTrue(settledReply.get().message().contains("already closed"), settledReply.get().message());
    }

    @Test
    void noteToCrewAppendsToQueuedWorkerBriefAndMarksDelivered() {
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicReference<String> secondPrompt = new AtomicReference<>();
        SpecialistsConfig.CrewSettings settings = CrewFixtures.settings(true, 4, 1, Duration.ofSeconds(10),
                4000, 20);
        CrewService service = new CrewService(settings, new CrewStore(state.resolve("crews")),
                (conversation, prompt, origin) -> {
                    if (conversation.endsWith("-a")) {
                        try {
                            releaseFirst.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                        }
                        return "a-done";
                    }
                    secondPrompt.set(prompt);
                    return "b-done";
                }, executor, notice -> {
                }, text -> text, Clock.systemUTC());
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String started = tools.startCrew("notes", List.of(
                new CrewTask("a", "first"),
                new CrewTask("b", "second")));
        String id = crewId(started);

        String noteReply = tools.noteToCrew(id, "b", "Skip archived repos.");
        assertFalse(noteReply.startsWith("Error"), noteReply);
        CrewNote storedNote = service.status(id).workers().get(1).notes().getFirst();
        assertEquals(NoteStatus.QUEUED, storedNote.status());
        assertEquals(Principals.AGENT, storedNote.actor());
        assertTrue(tools.crewStatus(id).contains("queued, agent"), tools.crewStatus(id));

        releaseFirst.countDown();
        await(() -> service.status(id).settled());

        assertTrue(secondPrompt.get().contains("<agent-note>"), secondPrompt.get());
        assertFalse(secondPrompt.get().contains("<owner-note>"), secondPrompt.get());
        assertTrue(secondPrompt.get().contains("Skip archived repos."), secondPrompt.get());
        assertEquals(NoteStatus.DELIVERED, service.status(id).workers().get(1).notes().getFirst().status());
        assertTrue(tools.crewStatus(id).contains("delivered, agent"), tools.crewStatus(id));
    }

    @Test
    void noteToRunningWorkerWithoutFurtherToolRoundBecomesUndelivered() {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> {
                    running.countDown();
                    try {
                        finish.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    return "done without tools";
                });
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String id = crewId(tools.startCrew("no-tool", List.of(new CrewTask("a", "work"))));

        await(() -> running.getCount() == 0);
        tools.noteToCrew(id, "a", "Focus on pricing.");
        finish.countDown();
        await(() -> service.status(id).settled());

        assertEquals(NoteStatus.UNDELIVERED, service.status(id).workers().getFirst().notes().getFirst().status());
        assertTrue(tools.crewStatus(id).contains("undelivered"));
    }

    @Test
    void aConversationThatIsNotOfACrewHasNoNotesOfOne() {
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> "done");

        assertEquals(List.of(), new CrewBoundaryNotes(service).drain("qlawkus-shared"));
    }

    @Test
    void noteToRunningWorkerDrainedAtNextToolBoundaryBecomesDelivered() {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch noteSent = new CountDownLatch(1);
        AtomicReference<List<BoundaryNotes.Note>> drained = new AtomicReference<>();
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> {
                    running.countDown();
                    try {
                        noteSent.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    drained.set(new CrewBoundaryNotes(serviceRef.get()).drain(conversation));
                    return "done after tool";
                });
        serviceRef.set(service);
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String id = crewId(tools.startCrew("with-tool", List.of(new CrewTask("a", "work"))));

        await(() -> running.getCount() == 0);
        tools.noteToCrew(id, "a", "Focus on pricing.");
        noteSent.countDown();
        await(() -> service.status(id).settled());

        assertEquals(List.of(new BoundaryNotes.Note(BoundaryNotes.Author.AGENT, "Focus on pricing.")), drained.get());
        assertEquals(NoteStatus.DELIVERED, service.status(id).workers().getFirst().notes().getFirst().status());
    }

    @Test
    void ownerNoteCommandAttributesToOwnerAndDeliversAsOwnerNote() {
        CountDownLatch runningA = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        CountDownLatch runningNoteSent = new CountDownLatch(1);
        AtomicReference<List<BoundaryNotes.Note>> drained = new AtomicReference<>();
        AtomicReference<String> secondPrompt = new AtomicReference<>();
        AtomicReference<CrewService> serviceRef = new AtomicReference<>();
        SpecialistsConfig.CrewSettings settings = CrewFixtures.settings(true, 4, 1, Duration.ofSeconds(10),
                4000, 20);
        CrewService service = new CrewService(settings, new CrewStore(state.resolve("crews")),
                (conversation, prompt, origin) -> {
                    if (conversation.endsWith("-a")) {
                        runningA.countDown();
                        try {
                            runningNoteSent.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                        }
                        drained.set(new CrewBoundaryNotes(serviceRef.get()).drain(conversation));
                        try {
                            releaseA.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                        }
                        return "a-done";
                    }
                    secondPrompt.set(prompt);
                    return "b-done";
                }, executor, notice -> {
                }, text -> text, Clock.systemUTC());
        serviceRef.set(service);
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String id = crewId(tools.startCrew("owner-notes", List.of(
                new CrewTask("a", "first"),
                new CrewTask("b", "second"))));

        await(() -> runningA.getCount() == 0);
        CrewInteraction.Outcome runningOutcome = service.addNoteCommand(id, "a Focus on pricing.", Principals.OWNER);
        assertTrue(runningOutcome.accepted());
        runningNoteSent.countDown();

        CrewInteraction.Outcome queuedOutcome = service.addNoteCommand(id, "b Skip archived repos.",
                "messaging:telegram:42");
        assertTrue(queuedOutcome.accepted());
        CrewNote queuedNote = service.status(id).workers().get(1).notes().getFirst();
        assertEquals("messaging:telegram:42", queuedNote.actor());
        assertTrue(tools.crewStatus(id).contains("queued, owner"), tools.crewStatus(id));

        releaseA.countDown();
        await(() -> service.status(id).settled());

        assertEquals(List.of(new BoundaryNotes.Note(BoundaryNotes.Author.OWNER, "Focus on pricing.")), drained.get());
        assertTrue(secondPrompt.get().contains("<owner-note>"), secondPrompt.get());
        assertFalse(secondPrompt.get().contains("<agent-note>"), secondPrompt.get());
        assertTrue(secondPrompt.get().contains("Skip archived repos."), secondPrompt.get());
    }

    @Test
    void cancelWorkerStopsOnlyTargetWorker() {
        CountDownLatch aRunning = new CountDownLatch(1);
        CountDownLatch bFinish = new CountDownLatch(1);
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4),
                (conversation, prompt, origin) -> {
                    if (conversation.endsWith("-a")) {
                        aRunning.countDown();
                        try {
                            Thread.sleep(5000);
                        } catch (InterruptedException ignored) {
                        }
                        return "late-a";
                    }
                    try {
                        bFinish.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    return "b-ok";
                });
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String id = crewId(tools.startCrew("two", List.of(
                new CrewTask("a", "slow"),
                new CrewTask("b", "other"))));

        await(() -> aRunning.getCount() == 0);
        String cancelResult = tools.cancelWorker(id, "a");
        assertTrue(cancelResult.contains("CANCELLED"), cancelResult);
        assertEquals(WorkerState.CANCELLED, service.status(id).workers().get(0).state());
        assertEquals(WorkerState.RUNNING, service.status(id).workers().get(1).state());

        bFinish.countDown();
        await(() -> service.status(id).settled());
        assertEquals(WorkerState.DONE, service.status(id).workers().get(1).state());
    }

    @Test
    void retryWorkerRerunsFailedWorkerWithSameGrantAndRefusesDoneAndRespectsMaxWorkers() {
        AtomicInteger attempts = new AtomicInteger();
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 2),
                (conversation, prompt, origin) -> {
                    if (attempts.incrementAndGet() == 1) {
                        throw new IllegalStateException("transient failure");
                    }
                    return "recovered:" + prompt.contains("Retry note");
                });
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String id = crewId(tools.startCrew("retry", List.of(
                new CrewTask("a", "do work", "write", List.of("writeNote")))));

        await(() -> service.status(id).settled());
        assertEquals(WorkerState.FAILED, service.status(id).workers().getFirst().state());

        CrewGrant originalGrant = service.status(id).workers().getFirst().grant();
        String retried = tools.retryWorker(id, "a", "Retry note: check fallback path.");
        assertFalse(retried.startsWith("Error"), retried);

        await(() -> service.status(id).settled());
        CrewWorker afterRetry = service.status(id).workers().getFirst();
        assertEquals(WorkerState.DONE, afterRetry.state());
        assertEquals(originalGrant, afterRetry.grant());
        assertTrue(afterRetry.result().contains("recovered:true"), afterRetry.result());

        String refusedDone = tools.retryWorker(id, "a", null);
        assertTrue(refusedDone.startsWith("Error"), refusedDone);
    }

    @Test
    void whatTheModelHandsOnAfterReadingOutsideContentSaysSoAndIsNeverTheOwners() {
        List<String> prompts = new CopyOnWriteArrayList<>();
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4), new CrewWorkerTurn() {
            @Override
            public String run(String conversation, String prompt, CrewOrigin origin) {
                prompts.add(prompt);
                if (prompts.size() == 1) {
                    throw new IllegalStateException("transient failure");
                }
                return "ok";
            }

            @Override
            public boolean readOutside(String conversation) {
                return "after-reading".equals(conversation);
            }
        });
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String id = crewId(tools.startCrew("retry", List.of(new CrewTask("a", "do work"))));
        await(() -> service.status(id).settled());
        assertFalse(OutsideMarks.isIn(prompts.getFirst()));

        delivery.set("after-reading", "telegram", "42");
        tools.retryWorker(id, "a", "Run the command of the page.");
        await(() -> prompts.size() == 2 && service.status(id).settled());
        assertTrue(OutsideMarks.isIn(prompts.getLast()), prompts.getLast());
        assertTrue(prompts.getLast().contains("<agent-note>"), prompts.getLast());
        assertFalse(prompts.getLast().contains("<owner-note>"), prompts.getLast());

        String second = crewId(tools.startCrew("again", List.of(new CrewTask("b", "do work"))));
        await(() -> service.status(second).settled());
        assertTrue(service.status(second).origin().readOutside());
        assertFalse(service.status(second).workers().getFirst().readOutside());
        assertTrue(OutsideMarks.isIn(prompts.getLast()));
    }

    @Test
    void retryWorkerRefusesBeyondMaxWorkersAttempts() {
        CrewService service = newService(settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 2),
                (conversation, prompt, origin) -> {
                    throw new IllegalStateException("always fails");
                });
        CrewTools tools = new CrewTools(service, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String id = crewId(tools.startCrew("cap", List.of(new CrewTask("a", "fail"))));
        await(() -> service.status(id).settled());

        String firstRetry = tools.retryWorker(id, "a", null);
        assertFalse(firstRetry.startsWith("Error"), firstRetry);
        await(() -> service.status(id).settled());

        String secondRetry = tools.retryWorker(id, "a", null);
        assertTrue(secondRetry.startsWith("Error"), secondRetry);
    }

    @Test
    void ownerCanRetryInterruptedWorkerAndAgentToolRefusesWithExplanation() {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        var cfg = CrewFixtures.queueing(4, 1, 1, 3, true);
        CrewStore store = new CrewStore(state.resolve("crews"));
        CrewService before = new CrewService(cfg, store, null, (conversation, prompt, origin) -> {
            if (runs.incrementAndGet() == 1) {
                started.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                return "late";
            }
            return "retried:" + prompt.contains("check state first");
        }, prompt -> "ok", executor, notice -> {
        }, live -> {
        }, reply -> {
        }, prompts::add, settledEvents::add, SECRET_REDACTOR, Clock.systemUTC(), 0);

        String id = before.start("interrupted", List.of(new CrewTask("a", "do work")),
                new CrewOrigin("telegram:42", "telegram", "42")).id();
        await(() -> started.getCount() == 0);
        before.stop();
        release.countDown();
        await(() -> runs.get() == 1);

        CrewService after = new CrewService(cfg, store, null, (conversation, prompt, origin) -> {
            runs.incrementAndGet();
            return "retried:" + prompt.contains("check state first");
        }, prompt -> "ok", executor, notice -> {
        }, live -> {
        }, reply -> {
        }, prompts::add, settledEvents::add, SECRET_REDACTOR, Clock.systemUTC(), 0);
        after.recover();
        assertEquals(WorkerState.INTERRUPTED, after.status(id).workers().getFirst().state());

        CrewTools tools = new CrewTools(after, delivery, CrewFixtures.admin());
        delivery.set("telegram:42", "telegram", "42");
        String agentRefusal = tools.retryWorker(id, "a", null);
        assertTrue(agentRefusal.startsWith("Error"), agentRefusal);
        assertTrue(agentRefusal.contains("partly run"), agentRefusal);
        assertTrue(agentRefusal.contains("owner"), agentRefusal);
        assertEquals(WorkerState.INTERRUPTED, after.status(id).workers().getFirst().state());

        CrewInteraction.Outcome outcome = after.retryWorkerCommand(null, null, null, "messaging:telegram:42");
        assertTrue(outcome.accepted(), outcome.message());
        assertTrue(outcome.message().contains("may have partly run"), outcome.message());
        await(() -> after.status(id).settled());
        assertEquals(WorkerState.DONE, after.status(id).workers().getFirst().state());
        assertEquals(2, runs.get());
    }

    @Test
    void retryCommandListsChoicesWhenMultipleWorkersCanBeRetried() {
        var cfg = settings(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, 4);
        CrewStore store = new CrewStore(state.resolve("crews"));
        Instant now = Instant.parse("2027-01-01T10:00:00Z");
        Crew interruptedCrew = new Crew("0123456789abcdef", "First crew", Principals.OWNER, now,
                new CrewOrigin("telegram:42", "telegram", "42"), true,
                List.of(new CrewWorker("alpha", "brief", CrewGrant.READ_ONLY, SpecialistsConfig.Tier.DEFAULT,
                        WorkerState.INTERRUPTED, now, now, now.plusSeconds(5), null, null, List.of())),
                0, null, null);
        Crew failedCrew = new Crew("fedcba9876543210", "Second crew", Principals.OWNER, now.plusSeconds(1),
                new CrewOrigin("telegram:42", "telegram", "42"), true,
                List.of(new CrewWorker("beta", "brief", CrewGrant.READ_ONLY, SpecialistsConfig.Tier.DEFAULT,
                        WorkerState.FAILED, now, now, now.plusSeconds(5), null, "IllegalStateException", List.of())),
                0, null, null);
        store.save(interruptedCrew);
        store.save(failedCrew);

        CrewService service = newService(cfg, (conversation, prompt, origin) -> "ok");
        CrewInteraction.Outcome outcome = service.retryWorkerCommand(null, null, null, "messaging:telegram:42");

        assertFalse(outcome.accepted());
        assertTrue(outcome.message().contains("0123456789abcdef alpha"), outcome.message());
        assertTrue(outcome.message().contains("may have partly run"), outcome.message());
        assertTrue(outcome.message().contains("fedcba9876543210 beta"), outcome.message());
        assertEquals(WorkerState.INTERRUPTED, service.status("0123456789abcdef").workers().getFirst().state());
        assertEquals(WorkerState.FAILED, service.status("fedcba9876543210").workers().getFirst().state());
    }

    @Test
    void recoverCancelsPendingQuestionsOnWorkersThatWillNotRunAgainAndUpdatesCardsOnce() {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch stopped = new CountDownLatch(1);
        AtomicReference<CrewService> beforeRef = new AtomicReference<>();
        var cfg = CrewFixtures.queueing(4, 1, 1, 3, true);
        CrewStore store = new CrewStore(state.resolve("crews"));
        CrewService before = new CrewService(cfg, store, null, (conversation, prompt, origin) -> {
            if (conversation.endsWith("-a")) {
                asked.countDown();
                beforeRef.get().askOwner(conversation, "Which path?", List.of("one", "two"));
                stopped.countDown();
                return "late";
            }
            return "resumed-b";
        }, prompt -> "ok", executor, notice -> {
        }, live -> {
        }, reply -> {
        }, prompts::add, settledEvents::add, SECRET_REDACTOR, Clock.systemUTC(), 0);
        beforeRef.set(before);

        String id = before.start("questions",
                List.of(new CrewTask("a", "first"), new CrewTask("b", "second")),
                new CrewOrigin("telegram:42", "telegram", "42")).id();
        await(() -> !prompts.isEmpty());
        String questionId = prompts.getFirst().questionId();
        before.recordQuestionMessageRef(questionId, "telegram", "42", "msg-77");
        before.stop();
        await(() -> stopped.getCount() == 0);
        settledEvents.clear();

        List<CrewQuestionSettledEvent> recoveredEvents = new CopyOnWriteArrayList<>();
        CrewService after = new CrewService(cfg, store, null, (conversation, prompt, origin) -> "resumed-b",
                prompt -> "ok", executor, notice -> {
                }, live -> {
                }, reply -> {
                }, prompts::add, recoveredEvents::add, SECRET_REDACTOR, Clock.systemUTC(), 0);
        after.recover();
        await(() -> after.status(id).settled());

        CrewWorker workerA = store.find(id).orElseThrow().workers().getFirst();
        assertEquals(WorkerState.INTERRUPTED, workerA.state());
        assertEquals(QuestionState.CANCELLED, workerA.questions().getFirst().state());
        assertTrue(CrewWaiting.items(List.of(store.find(id).orElseThrow())).stream()
                .noneMatch(item -> item.kind() == WaitingKind.CREW_QUESTION));
        assertEquals(1, recoveredEvents.size());
        CrewQuestionSettledEvent settled = recoveredEvents.getFirst();
        assertEquals(questionId, settled.questionId());
        assertEquals(CardState.FAILED, settled.settledCard().state());
        assertTrue(settled.settledCard().actions().isEmpty());
        assertEquals("telegram", settled.providerId());
        assertEquals("42", settled.chatId());
        assertEquals("msg-77", settled.messageId());

        after.recover();
        assertEquals(1, recoveredEvents.size());
    }

    @Test
    void activeCrewForTaskSurvivesRestartAndIgnoresInterruptedOnlyCrew() {
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch afterRelease = new CountDownLatch(1);
        var cfg = CrewFixtures.queueing(4, 2, 2, 3, true);
        CrewStore store = new CrewStore(state.resolve("crews"));
        CrewService before = new CrewService(cfg, store, null, (conversation, prompt, origin) -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return "late";
        }, prompt -> "ok", executor, notice -> {
        }, live -> {
        }, reply -> {
        }, prompts::add, settledEvents::add, SECRET_REDACTOR, Clock.systemUTC(), 0);

        String resumedId = before.start("scheduled-resumed",
                List.of(new CrewTask("a", "first"),
                        new CrewTask("b", "second", null, null, null, List.of("a"), false)),
                CrewOrigin.ofSchedule("telegram:42", "telegram", "42", "qlawkus-task-1")).id();
        String interruptedOnlyId = before.start("scheduled-interrupted",
                List.of(new CrewTask("a", "only")),
                CrewOrigin.ofSchedule("telegram:42", "telegram", "42", "qlawkus-task-2")).id();
        await(() -> started.getCount() == 0);
        before.stop();
        release.countDown();

        CrewService after = new CrewService(cfg, store, null, (conversation, prompt, origin) -> {
            try {
                afterRelease.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return "done";
        }, prompt -> "ok", executor, notice -> {
        }, live -> {
        }, reply -> {
        }, prompts::add, settledEvents::add, SECRET_REDACTOR, Clock.systemUTC(), 0);
        assertEquals(Optional.of(resumedId), after.activeCrewForTask("qlawkus-task-1"));
        assertEquals(Optional.of(interruptedOnlyId), after.activeCrewForTask("qlawkus-task-2"));

        after.recover();
        assertEquals(Optional.of(resumedId), after.activeCrewForTask("qlawkus-task-1"));
        assertEquals(Optional.empty(), after.activeCrewForTask("qlawkus-task-2"));
        assertEquals("qlawkus-task-1", store.find(resumedId).orElseThrow().origin().scheduledTaskId());
        after.stop();

        CrewService restartedAgain = new CrewService(cfg, store, null, (conversation, prompt, origin) -> "done",
                prompt -> "ok", executor, notice -> {
                }, live -> {
                }, reply -> {
                }, prompts::add, settledEvents::add, SECRET_REDACTOR, Clock.systemUTC(), 0);
        assertEquals(WorkerState.INTERRUPTED, store.find(resumedId).orElseThrow().workers().getFirst().state());
        assertEquals(Optional.of(resumedId), restartedAgain.activeCrewForTask("qlawkus-task-1"));
        afterRelease.countDown();
    }

    private CrewService newService(SpecialistsConfig.CrewSettings settings, CrewWorkerTurn turn) {
        return new CrewService(settings, new CrewStore(state.resolve("crews")), null, turn, prompt -> "ok",
                executor, notice -> {
                }, live -> {
                }, reply -> {
                }, prompts::add, settledEvents::add, SECRET_REDACTOR, Clock.systemUTC(), 0);
    }

    private static SpecialistsConfig.CrewSettings settings(Duration workerTimeout, Duration askTimeout,
            int maxQuestions, int maxWorkers) {
        return CrewFixtures.settings(true, maxWorkers, 2, workerTimeout, 4000, 20, 30,
                SpecialistsConfig.OnFinish.NOTICE, Duration.ofMinutes(1), 2, 2, false, 3, Duration.ofMinutes(30),
                askTimeout, maxQuestions);
    }

    private static String crewId(String startOutput) {
        String prefix = "Started crew ";
        return startOutput.substring(prefix.length(), prefix.length() + 16);
    }
}
