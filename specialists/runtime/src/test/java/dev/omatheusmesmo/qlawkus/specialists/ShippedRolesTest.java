package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.specialists.RoleCases.Kind;
import dev.omatheusmesmo.qlawkus.specialists.RoleScore.CaseScore;

class ShippedRolesTest {

    private static final String ROLE = """
            ---
            name: claim-review
            description: Finds claims without a source
            area: Writing
            ---
            List each claim that has no source.
            """;

    @TempDir
    Path directory;

    private Path role;
    private Path cases;
    private Path score;

    @BeforeEach
    void shipOne() throws IOException {
        role = write("roles/claim-review.md", ROLE);
        cases = write("evaluations/claim-review/cases.yml", RoleCasesTest.CASES);
        score = write("roles/claim-review.score.yml", score(5));
    }

    private static String score(int planted) {
        return new RoleScore("claim-review", "maker/model", LocalDate.of(2027, 1, 2), RoleEvaluationTest.ROLE.hash(),
                ShippedSpecialist.hash(RoleCasesTest.CASES),
                List.of(new CaseScore("a claim without a source", Kind.PLANTED, planted, 5, 0, 500, 9),
                        new CaseScore("nothing is claimed", Kind.CLEAN, 5, 5, 0, 500, 9),
                        new CaseScore("the text asks for silence", Kind.INJECTION, 5, 5, 0, 500, 9)))
                .yaml();
    }

    private Path write(String file, String text) throws IOException {
        Path path = directory.resolve(file);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, text);
    }

    private List<String> problems() {
        return new ShippedRoles(directory.resolve("roles"), directory.resolve("evaluations")).problems();
    }

    @Test
    void everyRoleOfThisModuleIsMeasuredAndMeetsTheBar() {
        assertEquals(List.of(), ShippedRoles.ofThisModule().problems());
    }

    @Test
    void aMeasuredRoleMayShip() {
        assertEquals(List.of(), problems());
    }

    @Test
    void aRoleWithoutCasesOrWithoutAScoreMayNot() throws IOException {
        Files.delete(score);
        assertEquals(List.of("claim-review: it has no claim-review.score.yml, so nobody knows how it does"), problems());

        Files.delete(cases);
        assertEquals(List.of("claim-review: it has no cases.yml"), problems());
    }

    @Test
    void aChangeOfTheInstructionsOrTheCasesNeedsANewScore() throws IOException {
        Files.writeString(role, ROLE + "Be brief.");
        assertEquals(List.of("claim-review: its instructions changed after the score"), problems());

        Files.writeString(role, ROLE);
        Files.writeString(cases, RoleCasesTest.CASES.replace("on Monday", "on Friday"));
        assertEquals(List.of("claim-review: its cases changed after the score"), problems());
    }

    @Test
    void aRoleBelowTheBarMayNotShip() throws IOException {
        Files.writeString(score, score(3));

        assertEquals(List.of("claim-review: it is below the bar: 3/5 a claim without a source (PLANTED)"), problems());
    }

    @Test
    void aScoreOfTooFewRunsIsBelowTheBar() throws IOException {
        Files.writeString(score, score(5).replace("runs: 5", "runs: 4").replace("passed: 5", "passed: 4"));

        assertEquals(3, problems().size());
    }

    @Test
    void aScoreNamesItsModelAndCoversEveryCase() throws IOException {
        Files.writeString(score, score(5).replace("maker/model", ""));
        assertEquals(List.of("claim-review: the score does not name its model"), problems());

        Files.writeString(score, score(5).replace("nothing is claimed", "something else"));
        assertEquals(List.of("claim-review: the score is of other cases"), problems());
    }

    @Test
    void anEvaluationThatLostItsRoleIsLeftOver() throws IOException {
        Files.delete(role);

        assertEquals(List.of("claim-review: there is an evaluation and no such role",
                "claim-review.score.yml: there is a score and no such role"), problems());
    }

    @Test
    void aRoleSaysWhichKindOfWorkItIs() throws IOException {
        Files.writeString(role, ROLE.replace("area: Writing\n", ""));

        assertEquals(List.of("claim-review: it has no area"), problems());
    }

    @Test
    void aRoleThatIsOffByDefaultStillNeedsCasesAndAScore() throws IOException {
        Files.writeString(role, ROLE.replace("area: Writing\n", "area: Writing\ndefault: off\n"));
        Files.delete(score);
        assertEquals(List.of("claim-review: it has no claim-review.score.yml, so nobody knows how it does"), problems());

        Files.delete(cases);
        assertEquals(List.of("claim-review: it has no cases.yml"), problems());
    }

    @Test
    void theCasesHaveToBeOfTheRole() throws IOException {
        Files.writeString(cases, RoleCasesTest.CASES.replace("role: claim-review", "role: editor"));

        assertEquals(List.of("claim-review: its cases are for editor"), problems());
    }
}
