package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.model.ModelScope;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.json.JsonMapper;

class InTurnDelegationTest {

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();

    @TempDir
    Path directory;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterAll
    static void closeValidator() {
        VALIDATORS.close();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void inTurnRunOffersNoToolsSetsModelScopeTierAndReturnsResultWithoutBoardSideEffects() {
        AtomicReference<String> seenTier = new AtomicReference<>("unset");
        AtomicReference<ChatRequest> seenRequest = new AtomicReference<>();
        ChatModel recording = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                seenTier.set(ModelScope.pinnedTier().orElse("default"));
                seenRequest.set(request);
                return ChatResponse.builder().aiMessage(AiMessage.from("concise evidence")).build();
            }
        };
        SpecialistCatalog catalog = catalog(TestSettings.of(SpecialistsConfig.Tier.DEFAULT,
                SpecialistsConfig.Tier.FALLBACK));
        catalog.create(new SpecialistDefinition("fact-check", "Verify claims only.",
                SpecialistsConfig.Tier.FALLBACK, true));
        SpecialistRunner runner = new SpecialistRunner(catalog, executor, recording, recording, recording, recording,
                redactor(), TestSettings.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK));

        AgentDeliveryContext delivery = new AgentDeliveryContext();
        delivery.set("telegram:42", "telegram", "42");
        SpecialistTools tools = new SpecialistTools(catalog, runner, delivery, CrewFixtures.admin(),
                JsonMapper.builder().build());

        String output = tools.runSpecialists("fact-check", "sequence", "Claim: X.");

        assertTrue(output.contains("COMPLETE"), output);
        assertTrue(output.contains("concise evidence"), output);
        assertEquals(ServedTier.FALLBACK, seenTier.get());
        ChatRequest req = seenRequest.get();
        assertNotNull(req);
        assertTrue(req.toolSpecifications() == null || req.toolSpecifications().isEmpty());
        assertEquals(2, req.messages().size());
        assertTrue(req.messages().get(0) instanceof SystemMessage);
        assertTrue(req.messages().get(1) instanceof UserMessage);
        assertTrue(Files.notExists(directory.resolve("crews")));
    }

    @Test
    void inTurnRunStopsAtDeadlineAndReturnsTimeout() {
        ChatModel slow = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                try {
                    Thread.sleep(5_000);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                }
                return ChatResponse.builder().aiMessage(AiMessage.from("late")).build();
            }
        };
        TestSettings config = TestSettings.of(SpecialistsConfig.Tier.DEFAULT).withTimeout(1);
        SpecialistCatalog catalog = catalog(config);
        catalog.create(new SpecialistDefinition("slow", "Take too long.", SpecialistsConfig.Tier.DEFAULT, true));
        SpecialistRunner runner = new SpecialistRunner(catalog, executor, slow, slow, slow, slow, redactor(), config);

        List<SpecialistRunner.Result> results = runner.run(SpecialistRunner.Pattern.SEQUENCE, List.of("slow"),
                "Some snapshot.");

        assertEquals(1, results.size());
        assertEquals(SpecialistRunner.Status.TIMEOUT, results.getFirst().status());
        assertEquals("", results.getFirst().evidence());
    }

    @Test
    void inTurnRunFitsSnapshotAgainstContextWindowAndRejectsOverflow() {
        List<ChatMessage> captured = new ArrayList<>();
        ChatModel recording = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                captured.addAll(request.messages());
                return ChatResponse.builder().aiMessage(AiMessage.from("ok")).build();
            }
        };
        SpecialistsConfig.CrewSettings tinyWindow = new SpecialistsConfig.CrewSettings() {
            private final SpecialistsConfig.CrewSettings base = CrewFixtures.settings(true, 4, 2,
                    Duration.ofMinutes(10), 4000, 20);

            @Override
            public boolean enabled() {
                return base.enabled();
            }

            @Override
            public int maxWorkers() {
                return base.maxWorkers();
            }

            @Override
            public int maxActive() {
                return base.maxActive();
            }

            @Override
            public int maxQueued() {
                return base.maxQueued();
            }

            @Override
            public int concurrency() {
                return base.concurrency();
            }

            @Override
            public boolean resumeOnStart() {
                return base.resumeOnStart();
            }

            @Override
            public Duration workerTimeout() {
                return base.workerTimeout();
            }

            @Override
            public int maxResultChars() {
                return base.maxResultChars();
            }

            @Override
            public int retention() {
                return base.retention();
            }

            @Override
            public int maxToolCalls() {
                return base.maxToolCalls();
            }

            @Override
            public int maxToolResultChars() {
                return base.maxToolResultChars();
            }

            @Override
            public SpecialistsConfig.OnFinish onFinish() {
                return base.onFinish();
            }

            @Override
            public Duration replyTimeout() {
                return base.replyTimeout();
            }

            @Override
            public int maxDepth() {
                return base.maxDepth();
            }

            @Override
            public Duration maxDuration() {
                return base.maxDuration();
            }

            @Override
            public int contextTokens() {
                return 2048;
            }

            @Override
            public Duration askTimeout() {
                return base.askTimeout();
            }

            @Override
            public int maxQuestions() {
                return base.maxQuestions();
            }
        };
        TestSettings config = TestSettings.of(SpecialistsConfig.Tier.DEFAULT)
                .withLimits(512, 16_384, 6_144, 16_000)
                .withCrew(tinyWindow);
        SpecialistCatalog catalog = catalog(config);
        catalog.create(new SpecialistDefinition("tiny", "Check text.", SpecialistsConfig.Tier.DEFAULT, true));
        SpecialistRunner runner = new SpecialistRunner(catalog, executor, recording, recording, recording, recording,
                redactor(), config);

        List<SpecialistRunner.Result> results = runner.run(SpecialistRunner.Pattern.SEQUENCE, List.of("tiny"),
                "a".repeat(8_000));

        assertEquals(SpecialistRunner.Status.TOKEN_LIMIT, results.getFirst().status());
        assertTrue(captured.isEmpty());
    }

    @Test
    void inTurnRunEnforcesModelScopeBudgetBeforeCallingModel() {
        AtomicReference<String> observedScope = new AtomicReference<>();
        ChatModel recording = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                observedScope.set(ModelScope.pinnedTier().orElse("default"));
                ModelScope.admit();
                return ChatResponse.builder().aiMessage(AiMessage.from("done")).build();
            }
        };
        TestSettings config = TestSettings.of(SpecialistsConfig.Tier.DEFAULT);
        SpecialistCatalog catalog = catalog(config);
        catalog.create(new SpecialistDefinition("scoped", "Check text.", SpecialistsConfig.Tier.DEFAULT, true));
        SpecialistRunner runner = new SpecialistRunner(catalog, executor, recording, recording, recording, recording,
                redactor(), config);

        List<SpecialistRunner.Result> results = runner.run(SpecialistRunner.Pattern.SEQUENCE, List.of("scoped"),
                "short text");

        assertEquals(SpecialistRunner.Status.COMPLETE, results.getFirst().status());
        assertEquals("default", observedScope.get());
        assertNull(ModelScope.pinnedTier().orElse(null));
    }

    private SpecialistCatalog catalog(SpecialistsConfig config) {
        return new SpecialistCatalog(directory.resolve("specialists.json"), JsonMapper.builder().build(), config,
                redactor(), VALIDATORS.getValidator(), new ShippedSpecialists(List.of()));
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
