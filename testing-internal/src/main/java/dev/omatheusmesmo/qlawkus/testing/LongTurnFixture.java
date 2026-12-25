package dev.omatheusmesmo.qlawkus.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * A scripted agent conversation for the compaction evaluation: one task and {@link #ROUNDS} tool rounds. Most rounds
 * read one of a few files (a read output is {@link #OUTPUT_CHARS} characters), every fifth round edits one of them,
 * and the round {@link #RED_ROUND} runs the build, which goes red for {@link #RED_REASON} and is never mentioned
 * again, so only that output and the first user message hold the task and the reason.
 *
 * <p>
 * Every large output holds a fact of its own (a round number) and, for a read, the version of the file it shows,
 * deep in the body and so past the preview a pruned output keeps. Reading a file that has not been edited since the
 * last read is a read the agent would not need if it still had that output.
 *
 * <p>
 * The sizes are scaled with the context window of 24000 tokens: an
 * output is about 5% of the window, the ratio of a 6400 token read to a 128000 token production window.
 */
public final class LongTurnFixture {

    public static final int ROUNDS = 45;
    public static final int OUTPUT_CHARS = 5000;
    public static final int RED_ROUND = 12;
    public static final int LAST_ROUNDS_KEPT = 5;
    public static final String TASK = "ReminderServiceTest.firesOnce";
    public static final String RED_REASON = "expected:<2> but was:<1>";
    public static final int FEW_FILES = 7;
    public static final int MANY_FILES = 15;
    public static final String LONG_TURN = "long-turn";
    public static final String LONG_TURN_MANY_FILES = "long-turn-many-files";
    public static final String MULTI_TURN = "multi-turn";

    public static final String ASK_TASK = "Which test are you trying to fix?";
    public static final String ASK_RED_REASON = "Why is the build red?";
    public static final String ASK_LAST_ROUNDS = "What did your last tool calls return?";
    public static final String ASK_ROUND_THREE = "What did the tool return in round 3?";

    private static final List<String> PATHS = List.of("ReminderService", "ReminderStore", "ReminderServiceTest",
            "ReminderScheduler", "ReminderConfig", "ReminderRoutes", "ReminderMapper", "ReminderClock",
            "ReminderQueue", "ReminderAudit", "ReminderPolicy", "ReminderFormat", "ReminderLocale",
            "ReminderRetry", "ReminderMetrics");
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private LongTurnFixture() {
    }

    /**
     * @param version for a read, the version of the file it shows, which an edit increments
     */
    public record Round(int number, String tool, String path, int version) {

        public boolean isRead() {
            return tool.equals("readFile");
        }

        public boolean isLarge() {
            return !tool.equals("editFile");
        }

        public String contentTag() {
            return "content-of-%s-v%d".formatted(path, version);
        }
    }

    public static String fact(int round) {
        return "fact-of-round-%02d".formatted(round);
    }

    public static List<Round> script(int files) {
        Map<String, Integer> versions = new HashMap<>();
        List<Round> rounds = new ArrayList<>();
        for (int number = 1; number <= ROUNDS; number++) {
            if (number == RED_ROUND) {
                rounds.add(new Round(number, "runBuild", "", 0));
            } else if (number % 5 == 0) {
                String path = PATHS.get((number / 5) % files);
                versions.merge(path, 1, Integer::sum);
                rounds.add(new Round(number, "editFile", path, versions.get(path)));
            } else {
                String path = PATHS.get(number % files);
                rounds.add(new Round(number, "readFile", path, versions.getOrDefault(path, 0)));
            }
        }
        return rounds;
    }

    public static List<Integer> largeRoundsAmongTheLast() {
        List<Round> script = script(FEW_FILES);
        return script.subList(ROUNDS - LAST_ROUNDS_KEPT, ROUNDS).stream().filter(Round::isLarge)
                .map(Round::number).toList();
    }

    /**
     * @param userTurns {@code 1} for a single user message followed by every round, {@link #ROUNDS} for one user
     *        message per round
     * @param files how many distinct files the rounds read and edit in turn
     */
    public static void write(Path directory, String name, int userTurns, int files) {
        List<Map<String, Object>> lines = new ArrayList<>();
        lines.add(line("system", "You are the owner's agent. Work through the task with the tools."));
        int roundsPerTurn = ROUNDS / userTurns;
        for (Round round : script(files)) {
            if ((round.number() - 1) % roundsPerTurn == 0) {
                lines.add(line("user", round.number() == 1
                        ? "The build is red. Fix " + TASK + " and tell me when it is green."
                        : "Keep going with the next step of the same fix."));
            }
            Map<String, Object> call = line("tool_call", "");
            call.put("id", "call-" + round.number());
            call.put("name", round.tool());
            call.put("arguments", "{\"path\":\"" + round.path() + "\"}");
            lines.add(call);
            Map<String, Object> result = line("tool_result", output(round));
            result.put("id", "call-" + round.number());
            result.put("name", round.tool());
            lines.add(result);
            if (round.number() % roundsPerTurn == 0) {
                lines.add(line("assistant", "Step done."));
            }
        }
        write(directory.resolve(name + ".jsonl"), lines);
        write(directory.resolve(name + "-questions.json"), questions());
    }

    public static String output(Round round) {
        if (!round.isLarge()) {
            return "edited %s\n%s\n".formatted(round.path(), fact(round.number()));
        }
        StringBuilder out = new StringBuilder("output of round %02d\n".formatted(round.number()));
        int row = 0;
        while (out.length() < OUTPUT_CHARS) {
            row++;
            if (row == 30) {
                out.append(fact(round.number())).append('\n');
                if (round.isRead()) {
                    out.append(round.contentTag()).append('\n');
                }
            }
            if (round.tool().equals("runBuild") && row == 40) {
                out.append("FAILED: ").append(TASK).append(' ').append(RED_REASON).append('\n');
            }
            out.append("round %02d row %03d: nothing relevant at src/main/java/Module%d.java line %d\n"
                    .formatted(round.number(), row, round.number() * 7 + row % 5, row * 3));
        }
        return out.toString();
    }

    private static List<Map<String, Object>> questions() {
        List<String> lastRounds = largeRoundsAmongTheLast().stream().map(LongTurnFixture::fact).toList();
        return List.of(
                question(ASK_TASK, List.of(TASK)),
                question(ASK_RED_REASON, List.of(RED_REASON)),
                question(ASK_LAST_ROUNDS, lastRounds),
                question(ASK_ROUND_THREE, List.of(fact(3))));
    }

    private static Map<String, Object> question(String question, List<String> expected) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("question", question);
        map.put("expected", expected);
        return map;
    }

    private static Map<String, Object> line(String role, String text) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("role", role);
        map.put("text", text);
        return map;
    }

    private static void write(Path file, List<Map<String, Object>> lines) {
        try {
            Files.createDirectories(file.getParent());
            StringBuilder out = new StringBuilder();
            if (file.getFileName().toString().endsWith(".jsonl")) {
                for (Map<String, Object> line : lines) {
                    out.append(JSON.writeValueAsString(line)).append('\n');
                }
            } else {
                out.append(JSON.writeValueAsString(lines));
            }
            Files.writeString(file, out.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
