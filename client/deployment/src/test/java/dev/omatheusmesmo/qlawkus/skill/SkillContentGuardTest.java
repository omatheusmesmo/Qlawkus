package dev.omatheusmesmo.qlawkus.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

class SkillContentGuardTest {

    private static final String SECRET = "example-configured-value";

    private SkillContentGuard guard;

    @BeforeEach
    void aConfiguredSecret() {
        ChildEnvironment environment = mock(ChildEnvironment.class);
        when(environment.configuredSecrets()).thenReturn(Map.of("EXAMPLE_TOKEN", SECRET));
        guard = new SkillContentGuard(new SecretRedactor(environment));
    }

    @ParameterizedTest(name = "{1}: {0}")
    @CsvSource(delimiter = '|', value = {
            "Post to channel 123456789012345678                             | a long number",
            "Open https://example.com/feed?cursor=abcdefghijklmnopqrst      | a web address",
            "Clone https://owner:pass@example.com/repo                      | a web address",
            "Report the numbers of 2026-08-20                               | a calendar date",
            "Report the numbers of 20/08/2026                               | a calendar date",
            "Report the numbers of August 20, 2026                          | a calendar date",
            "Report the numbers of 20 Aug 2026                              | a calendar date",
            "Envie os dados de 20 de agosto de 2026                         | a calendar date",
            "Send it to someone@company.example.co                          | an email address",
            "Copy someone@company.example.co.                               | an email address",
            "Log in with example-configured-value                           | a secret",
            "curl -H 'Authorization: Bearer abcdefghijklmnopqrstuvwxyz0123' | a secret",
            "Open https://example.com/feed?token=short                      | a secret" })
    void whatOnlyWorksHereIsRefusedInTheStepsAndInTheDescription(String text, String what) {
        for (Skill skill : new Skill[] { new Skill("x", "Generic", "1. Start\n2. " + text),
                new Skill("x", text, "1. Start") }) {
            String refusal = guard.refusal(skill).orElseThrow(() -> new AssertionError("accepted: " + text));
            assertTrue(refusal.contains(what), refusal);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Post to channel <channel-id>",
            "Open https://example.com/feed?cursor=<the cursor of the last page>",
            "Open https://example.com/feed?token=$FEED_TOKEN and https://example.com/a?key={api_key}",
            "Clone https://<user>:<password>@example.com/repo",
            "curl -H 'Authorization: Bearer <token>' https://example.com\n3. Read the answer",
            "Report the numbers of <yyyy-mm-dd>",
            "Send it to <email of the customer>",
            "Send it to someone@example.com",
            "Send it to bot@example.test",
            "Read https://example.com/<city>?format=3&units=metric#today",
            "curl -H 'X-Example-Api-Version: 2022-11-28' https://example.com",
            "Push to git@example.com:owner/repo.git",
            "Wait 1000000 ms, then keep 12 of 2026 rows and 10/12 of the disk",
            "In May 2026 rows look different" })
    void whatIsWrittenForAnyDayPasses(String text) {
        assertEquals(Optional.empty(), guard.refusal(new Skill("x", "Generic", "1. Start\n2. " + text)));
    }

    @Test
    void theRefusalDoesNotRepeatTheValue() {
        String refusal = guard.refusal(new Skill("x", "Generic", "1. Log in with " + SECRET)).orElseThrow();

        assertTrue(!refusal.contains(SECRET) && refusal.contains("<"), refusal);
    }

    @Test
    void aVeryLongAddressIsReadToItsEnd() {
        String text = "Send it to someone@company" + ".part".repeat(50_000) + ".co";

        assertTrue(guard.refusal(new Skill("x", "Generic", text)).orElseThrow().contains("an email address"));
    }

    @Test
    void aSkillWithoutTextPasses() {
        assertEquals(Optional.empty(), guard.refusal(new Skill("x", null, null)));
    }
}
