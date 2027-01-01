package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.VerificationConfig;
import dev.omatheusmesmo.qlawkus.dto.VerificationResult;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;

@DisabledOnOs(OS.WINDOWS)
class ProjectVerificationTest {

    private static final String CONVERSATION = "conversation";

    @TempDir
    Path root;

    private Path project;
    private RunAsShellFixture shell;

    @BeforeEach
    void workspace() throws IOException {
        project = Files.createDirectories(root.resolve("demo"));
        Files.writeString(project.resolve("source.txt"), "one");
        shell = new RunAsShellFixture(root);
    }

    @Test
    void aPassingCommandIsReportedInTheReplyAfterAnEdit() throws IOException {
        var verifications = verifications("echo all good", "30s");
        var tool = tool(verifications);
        verifications.begin(CONVERSATION);
        edit("two");

        VerificationResult result = tool.verifyProject("demo");

        assertEquals("passed", result.outcome());
        assertEquals(0, result.exitCode());
        assertTrue(result.summary().contains("all good"), result.summary());
        assertEquals("Verified: `echo all good` passed in demo.", verifications.line(CONVERSATION).orElseThrow());
    }

    @Test
    void aFailingCommandIsReportedWithItsExitCode() throws IOException {
        var verifications = verifications("echo broken; exit 3", "30s");
        verifications.begin(CONVERSATION);
        edit("two");

        VerificationResult result = tool(verifications).verifyProject("demo");

        assertEquals("failed", result.outcome());
        assertEquals(3, result.exitCode());
        assertEquals("Verification failed: `echo broken; exit 3` in demo ended with exit code 3.",
                verifications.line(CONVERSATION).orElseThrow());
    }

    @Test
    void aCommandPastItsTimeoutIsStoppedAndReported() throws IOException {
        var verifications = verifications("sleep 30", "1s");
        verifications.begin(CONVERSATION);
        edit("two");

        VerificationResult result = tool(verifications).verifyProject("demo");

        assertEquals("timed_out", result.outcome());
        assertEquals("Verification failed: `sleep 30` in demo timed out after 1s.",
                verifications.line(CONVERSATION).orElseThrow());
    }

    @Test
    void anEditWithNoVerificationSaysSo() throws IOException {
        var verifications = verifications("echo ok", "30s");
        verifications.begin(CONVERSATION);
        edit("two");

        assertEquals("Not verified: files in demo changed and `echo ok` has not run since the last change.",
                verifications.line(CONVERSATION).orElseThrow());
    }

    @Test
    void anEditAfterThePassingRunMakesThatRunNotCount() throws IOException {
        var verifications = verifications("echo ok", "30s");
        verifications.begin(CONVERSATION);
        edit("two");
        tool(verifications).verifyProject("demo");
        edit("three, longer");

        assertTrue(verifications.line(CONVERSATION).orElseThrow().startsWith("Not verified:"));
    }

    @Test
    void aVerificationFromAnEarlierTurnDoesNotCoverALaterEdit() throws IOException {
        var verifications = verifications("echo ok", "30s");
        verifications.begin(CONVERSATION);
        tool(verifications).verifyProject("demo");
        verifications.line(CONVERSATION);

        verifications.begin(CONVERSATION);
        edit("three, longer");

        assertTrue(verifications.line(CONVERSATION).orElseThrow().startsWith("Not verified:"));
    }

    @Test
    void nothingChangedMeansNoLine() {
        var verifications = verifications("exit 1", "30s");
        verifications.begin(CONVERSATION);

        assertTrue(verifications.line(CONVERSATION).isEmpty());
        verifications.begin(CONVERSATION);
        tool(verifications).verifyProject("demo");
        assertTrue(verifications.line(CONVERSATION).isEmpty());
    }

    @Test
    void aShellWriteAndADeletionAreChangesWhileBuildOutputIsNot() throws IOException {
        var verifications = verifications("echo ok", "30s");
        verifications.begin(CONVERSATION);
        Files.createDirectories(project.resolve("target"));
        Files.writeString(project.resolve("target/out.bin"), "built");
        assertTrue(verifications.line(CONVERSATION).isEmpty());

        verifications.begin(CONVERSATION);
        Files.delete(project.resolve("source.txt"));
        assertTrue(verifications.line(CONVERSATION).isPresent());
    }

    @Test
    void aBaselineKeptUntilItsLineIsWrittenCoversAnEditBetweenTurns() throws IOException {
        var verifications = verifications("echo ok", "30s");
        verifications.begin(CONVERSATION);
        edit("two");
        verifications.begin(CONVERSATION);

        assertTrue(verifications.line(CONVERSATION).isPresent());
    }

    @Test
    void theModelNamesAProjectAndNeverACommand() throws IOException {
        var verifications = verifications("echo ok", "30s");
        Path marker = root.resolve("marker");

        VerificationResult result = tool(verifications).verifyProject("touch " + marker);

        assertEquals("unknown_project", result.outcome());
        assertTrue(result.summary().contains("demo"), result.summary());
        assertFalse(Files.exists(marker));
        List<Class<?>> parameters = Arrays.stream(ProjectVerificationTool.class.getMethods())
                .filter(method -> method.getName().equals("verifyProject"))
                .flatMap(method -> Arrays.stream(method.getParameterTypes()))
                .toList();
        assertEquals(List.of(String.class), parameters);
    }

    @Test
    void theCommandRunsInTheProjectDirectory() {
        var verifications = verifications("cat source.txt", "30s");

        assertTrue(tool(verifications).verifyProject("./demo/").summary().contains("one"));
    }

    @Test
    void theSummaryKeepsTheEndOfALongOutput() {
        var verifications = verifications("seq 1 2000; echo THE-END", "30s", 200);

        String summary = tool(verifications).verifyProject("demo").summary();

        assertTrue(summary.length() < 300, summary);
        assertTrue(summary.contains("THE-END"), summary);
        assertFalse(summary.contains("\n1\n"), summary);
    }

    @Test
    void outputAndCommandAreRedacted() throws IOException {
        SecretRedactor redactor = TestRedactors.withSecrets(Map.of("TOKEN", RunAsShellFixture.CANARY_VALUE));
        var verifications = new ProjectVerifications(
                config("echo " + RunAsShellFixture.CANARY_VALUE, "30s", 4000), shell.confinement, redactor);
        var tool = new ProjectVerificationTool(verifications, shell.shellTool(RunAsLauncher.disabled(), redactor));
        verifications.begin(CONVERSATION);
        edit("two");

        VerificationResult result = tool.verifyProject("demo");

        assertFalse(result.summary().contains(RunAsShellFixture.CANARY_VALUE), result.summary());
        assertFalse(result.command().contains(RunAsShellFixture.CANARY_VALUE), result.command());
        assertFalse(verifications.line(CONVERSATION).orElseThrow().contains(RunAsShellFixture.CANARY_VALUE));
    }

    @Test
    void noConfiguredProjectOffersNoToolAndKeepsNothing() throws IOException {
        var verifications = new ProjectVerifications(config(null, "30s", 4000), shell.confinement,
                TestRedactors.withNoConfiguredSecrets());
        verifications.begin(CONVERSATION);
        edit("two");

        assertFalse(tool(verifications).isUsable());
        assertTrue(verifications.line(CONVERSATION).isEmpty());
    }

    private void edit(String content) throws IOException {
        Files.writeString(project.resolve("source.txt"), content);
    }

    private ProjectVerifications verifications(String command, String timeout) {
        return verifications(command, timeout, 4000);
    }

    private ProjectVerifications verifications(String command, String timeout, int summary) {
        return new ProjectVerifications(config(command, timeout, summary), shell.confinement,
                TestRedactors.withNoConfiguredSecrets());
    }

    private ProjectVerificationTool tool(ProjectVerifications verifications) {
        return new ProjectVerificationTool(verifications, shell.shellTool(RunAsLauncher.disabled()));
    }

    static VerificationConfig config(String command, String timeout, int summary) {
        return config(command, timeout, summary, "demo");
    }

    static VerificationConfig config(String command, String timeout, int summary, String project) {
        Map<String, String> values = new HashMap<>();
        values.put("qlawkus.verification.max-summary-chars", Integer.toString(summary));
        if (command != null) {
            values.put("qlawkus.verification.projects." + project + ".command", command);
            values.put("qlawkus.verification.projects." + project + ".timeout", timeout);
        }
        return new SmallRyeConfigBuilder().withMapping(VerificationConfig.class)
                .withConverter(Duration.class, 200, value -> Duration.parse("PT" + value))
                .withSources(new PropertiesConfigSource(values, "test", 100)).build()
                .getConfigMapping(VerificationConfig.class);
    }

}
