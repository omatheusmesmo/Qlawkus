package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * How a shipped role did when it was measured, read from the {@code <id>.score.yml} next to it.
 *
 * @param measured the day, as an ISO date
 * @param passed the right answers of all its cases together
 */
@RegisterForReflection
public record ShippedScore(String model, String measured, int passed, int runs) {

    /** Reads the score of these instructions. One of other instructions says nothing about them and is refused. */
    public static ShippedScore parse(String yaml, String instructions) {
        JsonNode score;
        try {
            score = SpecialistFile.YAML.readTree(yaml);
        } catch (JacksonException malformed) {
            throw new IllegalArgumentException("the score is not valid YAML");
        }
        String model = score.path("model").asString("");
        String measured = score.path("measured").asString("");
        int passed = 0;
        int runs = 0;
        for (JsonNode one : score.path("cases")) {
            passed += one.path("passed").asInt(0);
            runs += one.path("runs").asInt(0);
        }
        if (model.isBlank() || measured.isBlank() || runs == 0) {
            throw new IllegalArgumentException("the score must name its model, its day and the runs of its cases");
        }
        if (!ShippedSpecialist.hash(instructions).equals(score.path("instructions").asString(""))) {
            throw new IllegalArgumentException("the score is of other instructions, so the role must be measured again");
        }
        return new ShippedScore(model, measured, passed, runs);
    }
}
