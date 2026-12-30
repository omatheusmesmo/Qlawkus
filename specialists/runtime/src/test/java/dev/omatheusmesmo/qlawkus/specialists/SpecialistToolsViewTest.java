package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.json.JsonMapper;

class SpecialistToolsViewTest {

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();

    @TempDir
    Path directory;

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final AtomicInteger modelCalls = new AtomicInteger();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private SpecialistCatalog catalog;
    private SpecialistTools tools;

    @AfterAll
    static void closeValidator() {
        VALIDATORS.close();
    }

    @BeforeEach
    void setUp() {
        SpecialistsConfig config = config();
        SecretRedactor redactor = new SecretRedactor(null) {
            @Override
            public String redact(String text) {
                return text;
            }
        };
        catalog = new SpecialistCatalog(directory.resolve("specialists.json"), JsonMapper.builder().build(), config,
                redactor, VALIDATORS.getValidator(), new ShippedSpecialists(List.of()));
        ChatModel model = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                modelCalls.incrementAndGet();
                throw new IllegalStateException("a view must not call a model");
            }
        };
        SpecialistRunner runner = new SpecialistRunner(catalog, executor, model, model, model, model, redactor, config);
        tools = new SpecialistTools(catalog, runner, delivery, CrewFixtures.admin(), JsonMapper.builder().build());
    }

    @AfterEach
    void tearDown() {
        delivery.clear();
        executor.shutdownNow();
    }

    @Test
    void showsTheTierStateAndFullInstructionsOfAKnownSpecialist() {
        catalog.create(new SpecialistDefinition("release-review",
                "Read the release notes.\nList every breaking change with the line that announces it.",
                SpecialistsConfig.Tier.FALLBACK, true));
        delivery.set("telegram:42", "telegram", "42");

        String view = tools.viewSpecialist("release-review");

        assertEquals("release-review (FALLBACK, enabled)\nInstructions:\nRead the release notes.\n"
                + "List every breaking change with the line that announces it.", view);
        assertEquals(0, modelCalls.get());
    }

    @Test
    void theListSaysWhatEachSpecialistIsForAndHowMuchTextARunTakes() {
        catalog.create(new SpecialistDefinition("release-review", "Read the notes.", SpecialistsConfig.Tier.FALLBACK,
                true, "Finds missing release notes", null));
        catalog.create(new SpecialistDefinition("style", "Read the page.", SpecialistsConfig.Tier.DEFAULT, false));
        delivery.set("telegram:42", "telegram", "42");

        assertEquals("""
                Permitted model tiers: [DEFAULT, FALLBACK]
                Snapshot limit: 16 KiB
                release-review (FALLBACK, enabled): Finds missing release notes
                style (DEFAULT, disabled)""", tools.listSpecialists());
    }

    @Test
    void showsADisabledSpecialistAndRefusesAnUnknownOne() {
        catalog.create(new SpecialistDefinition("old-review", "Review the old way.", SpecialistsConfig.Tier.DEFAULT,
                false));
        delivery.set("telegram:42", "telegram", "42");

        String disabled = tools.viewSpecialist("old-review");
        assertTrue(disabled.startsWith("old-review (DEFAULT, disabled)\n"), disabled);
        assertTrue(disabled.endsWith("Review the old way."), disabled);

        String unknown = tools.viewSpecialist("missing");
        assertTrue(unknown.startsWith("Error:"), unknown);
        assertTrue(tools.viewSpecialist("Not An Id").startsWith("Error:"));
        assertEquals(0, modelCalls.get());
    }

    @Test
    void needsTheSameOwnerConversationAsTheListButNotAnOwnerTurn() {
        catalog.create(new SpecialistDefinition("release-review", "Read the notes.", SpecialistsConfig.Tier.DEFAULT,
                true));

        assertEquals(tools.listSpecialists(), tools.viewSpecialist("release-review"));
        assertTrue(tools.viewSpecialist("release-review").contains("authenticated owner conversation"));

        delivery.set("qlawkus-crew-0123456789abcdef-research", "telegram", "42");
        String inWorker = tools.viewSpecialist("release-review");
        assertFalse(inWorker.startsWith("Not run"), inWorker);
        assertTrue(inWorker.endsWith("Read the notes."), inWorker);
        assertEquals(0, modelCalls.get());
    }

    private static SpecialistsConfig config() {
        return TestSettings.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK);
    }
}
