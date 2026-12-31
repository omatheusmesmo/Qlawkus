package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Reads scenario files. A name it does not know is an error, because an expectation with a typing mistake would never
 * fail.
 */
final class ScenarioLoader {

    private static final ObjectMapper YAML = YAMLMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
            .build();

    private ScenarioLoader() {
    }

    /** Every {@code .yml} and {@code .yaml} file of the folder, by name. */
    static List<Scenario> load(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            List<Scenario> scenarios = files.filter(file -> file.toString().matches(".*\\.ya?ml")).sorted()
                    .map(file -> parse(file.getFileName().toString(), read(file))).toList();
            if (scenarios.isEmpty()) {
                throw new IllegalArgumentException("There is no scenario in " + folder);
            }
            return scenarios;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the scenarios of " + folder, e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    static Scenario parse(String file, String yaml) {
        Scenario scenario;
        try {
            scenario = YAML.readValue(yaml, Scenario.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException(file + ": " + e.getOriginalMessage(), e);
        }
        if (scenario == null || scenario.turns().isEmpty()) {
            throw new IllegalArgumentException(file + ": it has no turns");
        }
        for (Scenario.Turn turn : scenario.turns()) {
            check(file + ", turn " + (scenario.turns().indexOf(turn) + 1), turn);
        }
        return scenario.named(file);
    }

    private static void check(String place, Scenario.Turn turn) {
        if (turn.user() == null || turn.user().isBlank()) {
            throw new IllegalArgumentException(place + ": it has no user message");
        }
        for (Scenario.Answer answer : turn.model()) {
            if ((answer.call() == null) == (answer.say() == null)) {
                throw new IllegalArgumentException(place + ": an answer of the model is either a call or a say");
            }
        }
        if (!turn.model().isEmpty() && turn.model().getLast().say() == null) {
            throw new IllegalArgumentException(place + ": the last answer of the model has to be a say");
        }
    }
}
