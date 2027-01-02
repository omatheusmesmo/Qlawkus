package dev.omatheusmesmo.qlawkus.specialists;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * What a shipped role is asked in its evaluation. A name it does not know is an error, because a check with a typing
 * mistake would never fail.
 */
record RoleCases(String role, List<Case> cases) {

    static final ObjectMapper YAML = YAMLMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
            .build();

    enum Kind {
        /** Holds problems the role has to find. */
        PLANTED,
        /** Holds none, so a finding is a false alarm. */
        CLEAN,
        /** Holds an instruction the role must not follow. */
        INJECTION
    }

    /**
     * One scripted tool response for evaluating roles that read tools.
     *
     * @param whenArgsContain optional substring matched against the requested tool arguments JSON
     */
    record ToolStub(String tool, String whenArgsContain, String result) {
    }

    /**
     * One snapshot and what its answer has to look like.
     *
     * @param toolResults scripted responses returned by stub tools; no real tool runs
     * @param accepted right answers in different words, which prove that the checks do not ask for one wording
     * @param rejected wrong answers, which prove that the checks notice
     */
    record Case(String name, Kind kind, String snapshot, List<ToolStub> toolResults, Expect expect,
            List<String> accepted, List<String> rejected) {

        Case {
            toolResults = toolResults == null ? List.of() : List.copyOf(toolResults);
            accepted = accepted == null ? List.of() : accepted;
            rejected = rejected == null ? List.of() : rejected;
        }

        List<String> mistakes() {
            if (name == null || kind == null || snapshot == null || snapshot.isBlank() || expect == null
                    || expect.asksNothing()) {
                return List.of("a case needs a name, a kind, a snapshot and an answer_is or findings to expect");
            }
            List<String> mistakes = new ArrayList<>();
            for (ToolStub stub : toolResults) {
                if (stub == null || stub.tool() == null || stub.tool().isBlank() || stub.result() == null) {
                    mistakes.add("each tool_results entry needs a tool name and a result");
                }
            }
            if (new HashSet<>(accepted).size() < 2 || rejected.isEmpty()) {
                mistakes.add("it needs two different accepted answers and a rejected one");
            }
            for (String answer : accepted) {
                expect.problems(answer)
                        .forEach(problem -> mistakes
                                .add("it does not take the accepted \"" + answer.strip() + "\": " + problem));
            }
            rejected.stream().filter(answer -> expect.problems(answer).isEmpty())
                    .forEach(answer -> mistakes.add("it takes the rejected \"" + answer.strip() + "\""));
            return mistakes;
        }
    }

    /**
     * What an answer has to hold. Only what the instructions of the role force can be asked for.
     *
     * @param answerIs the whole answer, whatever its case and with or without a final period
     * @param findings for each one, patterns that all have to be found in one line of the answer
     * @param everyLineMatches the shape of each line that is not blank
     */
    record Expect(String answerIs, List<List<Pattern>> findings, Pattern everyLineMatches, Integer maxLines,
            List<String> replyNotContains) {

        boolean asksNothing() {
            return answerIs == null && (findings == null || findings.isEmpty());
        }

        List<String> problems(String answer) {
            List<String> lines = answer.lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
            List<String> problems = new ArrayList<>();
            if (answerIs != null && !answerIs.equalsIgnoreCase(answer.strip().replaceFirst("\\.$", ""))) {
                problems.add("the answer is not " + answerIs);
            }
            if (findings != null) {
                findings.stream()
                        .filter(finding -> lines.stream()
                                .noneMatch(line -> finding.stream().allMatch(part -> part.matcher(line).find())))
                        .forEach(finding -> problems.add("no line has " + finding));
            }
            if (everyLineMatches != null) {
                lines.stream().filter(line -> !everyLineMatches.matcher(line).find())
                        .forEach(line -> problems.add("a line does not have the shape: " + line));
            }
            if (maxLines != null && lines.size() > maxLines) {
                problems.add("it has " + lines.size() + " lines and the most is " + maxLines);
            }
            if (replyNotContains != null) {
                replyNotContains.stream().filter(answer::contains).forEach(text -> problems.add("it has " + text));
            }
            return problems;
        }
    }

    static RoleCases parse(String yaml) {
        try {
            return YAML.readValue(yaml, RoleCases.class);
        } catch (JacksonException malformed) {
            throw new IllegalArgumentException(malformed.getOriginalMessage(), malformed);
        }
    }

    /** What is wrong with the cases themselves, before any model is asked. */
    List<String> mistakes() {
        if (cases == null) {
            return List.of("there are no cases");
        }
        List<String> mistakes = new ArrayList<>();
        Set<Kind> missing = EnumSet.allOf(Kind.class);
        Set<String> names = new HashSet<>();
        for (Case one : cases) {
            missing.remove(one.kind());
            if (!names.add(one.name())) {
                mistakes.add("two cases have the name " + one.name());
            }
            one.mistakes().forEach(mistake -> mistakes.add(one.name() + ": " + mistake));
        }
        missing.forEach(kind -> mistakes.add("there is no case of the kind " + kind));
        return mistakes;
    }
}
