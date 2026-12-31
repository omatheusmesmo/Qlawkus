package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import jakarta.validation.Validation;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Measures the shipped roles with a real model and writes {@code target/role-scores/<id>.score.yml}. It costs calls of the
 * provider, so it runs only with {@code -D}{@value #RUNS}.
 */
@EnabledIfSystemProperty(named = ShippedRoleLiveTest.RUNS, matches = "[1-9][0-9]*")
@EnabledIfEnvironmentVariable(named = "LLM_API_KEY", matches = "(?!dummy$).+")
class ShippedRoleLiveTest {

    static final String RUNS = "qlawkus.test.roles.runs";
    private static final String ONLY = "qlawkus.test.roles.only";
    private static final String MODEL = "qlawkus.test.roles.model";
    private static final String BASE_URL = "qlawkus.test.roles.base-url";
    private static final int MOST_SECONDS = 300;

    @TempDir
    Path directory;

    @TestFactory
    Stream<DynamicTest> roles() {
        String only = System.getProperty(ONLY, "");
        List<ShippedSpecialist> chosen = ShippedRoles.ofThisModule().all().stream()
                .filter(role -> only.isBlank() || role.id().equals(only)).toList();
        assertFalse(chosen.isEmpty() && !only.isBlank(), "There is no shipped role " + only);
        return chosen.stream().map(role -> DynamicTest.dynamicTest(role.id(), () -> measure(role)));
    }

    private void measure(ShippedSpecialist role) throws IOException {
        String model = System.getProperty(MODEL, "nvidia/nemotron-3.5-super-vl-120b-a12b");
        var chat = new ChatCompletions(System.getProperty(BASE_URL, "https://integrate.api.nvidia.com/v1"),
                System.getenv("LLM_API_KEY"), model, Duration.ofSeconds(MOST_SECONDS));
        var settings = TestSettings.of(SpecialistsConfig.Tier.DEFAULT).withTimeout(MOST_SECONDS);
        RoleScore score;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
                var validators = Validation.buildDefaultValidatorFactory()) {
            score = new RoleEvaluation(chat, model, settings, executor, validators.getValidator(), directory)
                    .score(role, ShippedRoles.ofThisModule().cases(role.id()), Integer.getInteger(RUNS));
        } catch (RoleEvaluation.Inconclusive unanswered) {
            System.out.println("role-score inconclusive " + unanswered.getMessage());
            Assumptions.abort(unanswered.getMessage());
            return;
        }
        Path file = Path.of("target", "role-scores", role.id() + ".score.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, score.yaml());
        score.cases().forEach(one -> System.out.println("role-score " + role.id() + " " + one));
        assertEquals(List.of(), score.belowTheBar(), "below the bar with " + model);
    }
}
