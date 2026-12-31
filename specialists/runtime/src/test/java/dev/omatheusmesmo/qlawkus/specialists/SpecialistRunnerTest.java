package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
import dev.langchain4j.model.ollama.OllamaChatRequestParameters;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.json.JsonMapper;

class SpecialistRunnerTest {

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();

    @TempDir
    Path directory;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Recording standard = new Recording("standard");
    private final Recording primary = new Recording("primary");
    private final Recording secondary = new Recording("secondary");
    private final Recording fallback = new Recording("fallback");

    @AfterAll
    static void closeValidator() {
        VALIDATORS.close();
    }

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    void aDefaultTierSpecialistAnswersThroughTheAgentsNormalModelChain() {
        var results = runner(catalog(SpecialistsConfig.Tier.DEFAULT)).run(SpecialistRunner.Pattern.SEQUENCE,
                List.of("reviewer"), "The release notes.");

        assertEquals(SpecialistRunner.Status.COMPLETE, results.getFirst().status());
        assertEquals("standard", results.getFirst().evidence());
        assertEquals(1, standard.requests.size());
        assertEquals(0, fallback.requests.size());
        assertFalse(standard.requests.getFirst().parameters() instanceof OllamaChatRequestParameters);
    }

    @Test
    void aPinnedTierStillReachesOnlyItsOwnModel() {
        var results = runner(catalog(SpecialistsConfig.Tier.FALLBACK)).run(SpecialistRunner.Pattern.SEQUENCE,
                List.of("reviewer"), "The release notes.");

        assertEquals("fallback", results.getFirst().evidence());
        assertEquals(1, fallback.requests.size());
        assertEquals(0, standard.requests.size());
        assertInstanceOf(OllamaChatRequestParameters.class, fallback.requests.getFirst().parameters());
    }

    @Test
    void everyLimitOfARunComesFromTheConfiguration() {
        var catalog = catalog(SpecialistsConfig.Tier.DEFAULT);
        var runner = runner(catalog, config().withLimits(600, 2_048, 512, 4_000));

        String refusal = assertThrows(SpecialistProblem.class, () -> runner.run(SpecialistRunner.Pattern.SEQUENCE,
                List.of("reviewer"), "x".repeat(2_049))).getMessage();
        assertTrue(refusal.contains("2 KiB"), refusal);
        assertEquals(SpecialistRunner.Status.COMPLETE, run(runner, "x".repeat(2_048)));
        assertEquals(600, standard.requests.getFirst().parameters().maxOutputTokens());

        standard.answer = "x".repeat(513);
        assertEquals(SpecialistRunner.Status.INVALID_RESPONSE, run(runner, "The release notes."));
        standard.answer = "Fine.";
        standard.usage = new TokenUsage(3_500, 500);
        assertEquals(SpecialistRunner.Status.COMPLETE, run(runner, "The release notes."));
        standard.usage = new TokenUsage(3_501, 500);
        assertEquals(SpecialistRunner.Status.TOKEN_LIMIT, run(runner, "The release notes."));
    }

    @Test
    void anAnswerCutAtTheOutputLimitIsNeverTakenForAWholeOne() {
        var runner = runner(catalog(SpecialistsConfig.Tier.DEFAULT));
        standard.finish = FinishReason.LENGTH;

        assertEquals(SpecialistRunner.Status.TOKEN_LIMIT, run(runner, "The release notes."));
        standard.answer = "";
        assertEquals(SpecialistRunner.Status.TOKEN_LIMIT, run(runner, "The release notes."));

        standard.finish = FinishReason.STOP;
        assertEquals(SpecialistRunner.Status.INVALID_RESPONSE, run(runner, "The release notes."));
    }

    private static SpecialistRunner.Status run(SpecialistRunner runner, String snapshot) {
        return runner.run(SpecialistRunner.Pattern.SEQUENCE, List.of("reviewer"), snapshot).getFirst().status();
    }

    private SpecialistRunner runner(SpecialistCatalog catalog) {
        return runner(catalog, config());
    }

    private SpecialistRunner runner(SpecialistCatalog catalog, SpecialistsConfig config) {
        return new SpecialistRunner(catalog, executor, standard, primary, secondary, fallback, redactor(), config);
    }

    private SpecialistCatalog catalog(SpecialistsConfig.Tier tier) {
        var catalog = new SpecialistCatalog(directory.resolve("specialists.json"), JsonMapper.builder().build(), config(),
                redactor(), VALIDATORS.getValidator(), new ShippedSpecialists(List.of()));
        catalog.create(new SpecialistDefinition("reviewer", "Review the text.", tier, true));
        return catalog;
    }

    private static SecretRedactor redactor() {
        return new SecretRedactor(null) {
            @Override
            public String redact(String text) {
                return text;
            }
        };
    }

    private static TestSettings config() {
        return TestSettings.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK);
    }

    private static final class Recording implements ChatModel {

        private String answer;
        private TokenUsage usage;
        private FinishReason finish;
        private final List<ChatRequest> requests = new ArrayList<>();

        Recording(String answer) {
            this.answer = answer;
        }

        @Override
        public synchronized ChatResponse doChat(ChatRequest request) {
            requests.add(request);
            return ChatResponse.builder().aiMessage(AiMessage.from(answer)).tokenUsage(usage).finishReason(finish)
                    .build();
        }
    }
}
