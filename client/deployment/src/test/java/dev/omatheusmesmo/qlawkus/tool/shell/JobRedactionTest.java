package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;

/**
 * A secret a job prints reaches neither the agent nor the disk: output is masked before it is written, so the
 * file the agent could read with the shell holds no secret either.
 */
@DisabledOnOs(OS.WINDOWS)
class JobRedactionTest {

    private static final String SECRET = RunAsShellFixture.CANARY_VALUE;

    @TempDir
    Path root;

    @Test
    void aPlantedSecretNeverAppearsInTheOutputTheCommandOrOnDisk() throws Exception {
        JobFixture fixture = new JobFixture(root);
        JobRegistry jobs = fixture.registry();
        JobInfo started = jobs.start("conversation-a", "echo token " + SECRET + "; echo " + SECRET + " again", null,
                "leaky " + SECRET);
        await().atMost(Duration.ofSeconds(10))
                .until(() -> !"running".equals(jobs.status("conversation-a", started.id()).state()));

        String text = jobs.output("conversation-a", started.id(), 0L, null).text();
        JobInfo status = jobs.status("conversation-a", started.id());

        assertFalse(text.contains(SECRET), text);
        assertTrue(text.contains("[redacted]"), text);
        assertFalse(status.command().contains(SECRET), status.command());
        assertFalse(status.label().contains(SECRET), status.label());
        assertFalse(started.command().contains(SECRET), started.command());
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                assertFalse(Files.readString(file).contains(SECRET), "found in " + file);
            }
        }
    }
}
