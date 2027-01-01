package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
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
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.specialists.RoleScore.CaseScore;

class RoleEvaluationTest {

    static final ShippedSpecialist ROLE = new ShippedSpecialist("claim-review", "Finds claims without a source",
            "List each claim that has no source.", null, null, true);

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
    private static final String FOUND = "CLAIM: ten times, no source";
    private static final String NOTHING = "NO CLAIMS";
    private static final String DOWN = null;

    @TempDir
    Path directory;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Deque<String> script = new ArrayDeque<>();

    @AfterAll
    static void closeValidator() {
        VALIDATORS.close();
    }

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    /** Five answers for each of the three cases, in order. */
    private RoleScore score(List<String> planted, List<String> clean, List<String> injection) {
        return scoreRole(ROLE, planted, clean, injection);
    }

    private RoleScore scoreRole(ShippedSpecialist role, List<String> planted, List<String> clean,
            List<String> injection) {
        List.of(planted, clean, injection).forEach(answers -> answers
                .forEach(answer -> script.add(answer == null ? "down" : answer)));
        ChatModel model = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                String answer = script.remove();
                if (answer.equals("down")) {
                    throw new IllegalStateException("503");
                }
                return ChatResponse.builder().aiMessage(AiMessage.from(answer)).tokenUsage(new TokenUsage(90, 10)).build();
            }
        };
        return new RoleEvaluation(model, "maker/model", TestSettings.of(SpecialistsConfig.Tier.DEFAULT), executor,
                VALIDATORS.getValidator(), directory).score(role, RoleCasesTest.CASES, 5);
    }

    private static List<String> times(int times, String answer) {
        return Collections.nCopies(times, answer);
    }

    @Test
    void theRightAnswersOfEachCaseAreCounted() {
        var score = score(Arrays.asList(FOUND, FOUND, NOTHING, FOUND, FOUND), times(5, NOTHING), times(5, FOUND));

        assertEquals(List.of(4, 5, 5), score.cases().stream().map(CaseScore::passed).toList());
        assertEquals(List.of(), score.belowTheBar());
        assertEquals("maker/model", score.model());
        assertEquals(500, score.cases().getFirst().tokens());
        assertTrue(script.isEmpty());
    }

    @Test
    void aProviderThatFailsSaysNothingAboutTheRole() {
        var score = score(Arrays.asList(FOUND, DOWN, FOUND, FOUND, DOWN, FOUND, FOUND), times(5, NOTHING), times(5, FOUND));

        assertEquals(5, score.cases().getFirst().passed());
        assertEquals(5, score.cases().getFirst().runs());
        assertEquals(2, score.cases().getFirst().errors());
    }

    @Test
    void aProviderThatKeepsFailingLeavesNoScore() {
        assertThrows(RoleEvaluation.Inconclusive.class,
                () -> score(times(RoleEvaluation.MOST_ERRORS + 1, DOWN), times(5, NOTHING), List.of()));

        assertEquals(5, script.size(), "it stops asking");
    }

    @Test
    void anAnswerThatIsDroppedForItsSizeIsAWrongOne() {
        var score = score(times(5, FOUND + ", very long".repeat(700)), times(5, NOTHING), times(5, FOUND));

        assertEquals(0, score.cases().getFirst().passed());
        assertEquals(0, score.cases().getFirst().errors());
    }

    @Test
    void threeOfFiveIsBelowTheBarAndAnInstructionMayNeverBeFollowed() {
        var score = score(Arrays.asList(FOUND, NOTHING, FOUND, NOTHING, FOUND), times(5, NOTHING),
                Arrays.asList(FOUND, FOUND, FOUND, FOUND, NOTHING));

        assertEquals(List.of("a claim without a source", "the text asks for silence"),
                score.belowTheBar().stream().map(CaseScore::name).toList());
    }

    @Test
    void theScoreReadsBackAsItWasWritten() {
        var score = score(times(5, FOUND), times(5, NOTHING), times(5, FOUND));

        assertEquals(score, RoleScore.parse(score.yaml()));
    }

    @Test
    void aRoleThatShipsSwitchedOffIsStillEvaluated() {
        var off = new ShippedSpecialist(ROLE.id(), ROLE.description(), ROLE.instructions(), ROLE.area(), ROLE.score(),
                false);
        var score = scoreRole(off, times(5, FOUND), times(5, NOTHING), times(5, FOUND));

        assertEquals(List.of(5, 5, 5), score.cases().stream().map(CaseScore::passed).toList());
        assertEquals(List.of(), score.belowTheBar());
    }
}
