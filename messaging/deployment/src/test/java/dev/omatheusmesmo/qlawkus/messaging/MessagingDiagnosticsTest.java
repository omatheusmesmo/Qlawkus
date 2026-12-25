package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;

class MessagingDiagnosticsTest {

    private static final String SECRET = "s3cr3t-value";
    // thrillhousebot:allow-secret synthetic test token matching bot token shape, never a real credential
    private static final String VALID_DISCORD_TOKEN = "MTIzNDU2Nzg5MDEyMzQ1Njcx.Yz9hYw.abcdefghijklmnopqrstuvwxyz";

    @Test
    void theEnabledAdaptersAreListedSortedAndOkWhenEveryTokenIsSet() {
        DiagnosticLine line = line(List.of("telegram", "discord"), Optional.of(VALID_DISCORD_TOKEN), Optional.of(SECRET));

        assertEquals("messaging", line.subsystem());
        assertEquals("adapters=discord,telegram enabled=2", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
        assertNull(line.action());
    }

    @Test
    void noAdapterIsReportedAsNone() {
        DiagnosticLine line = line(List.of(), Optional.empty(), Optional.empty());

        assertEquals("adapters=none enabled=0", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
    }

    @Test
    void anEnabledAdapterWithoutItsTokenIsDegradedWithTheAction() {
        DiagnosticLine line = line(List.of("telegram", "discord"), Optional.of(VALID_DISCORD_TOKEN), Optional.empty());

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("adapters=discord,telegram enabled=2 no-token=telegram", line.summary());
        assertEquals("Set the telegram token.", line.action());
    }

    @Test
    void aBlankTokenCountsAsMissing() {
        DiagnosticLine line = line(List.of("telegram", "discord"), Optional.of(VALID_DISCORD_TOKEN), Optional.of("   "));

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("adapters=discord,telegram enabled=2 no-token=telegram", line.summary());
    }

    @Test
    void theTokenValueNeverAppearsInAnyLine() {
        DiagnosticLine line = line(List.of("telegram", "discord"), Optional.of(VALID_DISCORD_TOKEN), Optional.of("   "));

        assertFalse(line.summary().contains(SECRET), line.summary());
        assertFalse(String.valueOf(line.action()).contains(SECRET), line.action());
    }

    @Test
    void aMalformedDiscordTokenMarksDiscordDegradedWithoutPrintingTheToken() {
        String wrongValue = "client-secret-not-a-bot-token";
        DiagnosticLine line = line(List.of("discord", "telegram"), Optional.of(wrongValue), Optional.of(SECRET));

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("adapters=discord,telegram enabled=2 malformed-token=discord", line.summary());
        assertTrue(line.action().contains("Discord Developer Portal"), line.action());
        assertFalse(line.summary().contains(wrongValue), line.summary());
        assertFalse(line.action().contains(wrongValue), line.action());
    }

    @Test
    void whatsappIsCheckedOnItsAccessTokenNotABotToken() {
        MessagingProvider whatsapp = provider("whatsapp");
        ProviderRegistry registry = mock(ProviderRegistry.class);
        when(registry.activeProviders()).thenReturn(List.of(whatsapp));
        Config withAccessToken = mock(Config.class);
        when(withAccessToken.getOptionalValue(eq("qlawkus.messaging.whatsapp.access-token"), eq(String.class)))
                .thenReturn(Optional.of(SECRET));
        Config withBotTokenOnly = mock(Config.class);
        when(withBotTokenOnly.getOptionalValue(eq("qlawkus.messaging.whatsapp.bot-token"), eq(String.class)))
                .thenReturn(Optional.of(SECRET));

        DiagnosticLine set = new MessagingDiagnostics(registry, withAccessToken).lines().get(0);
        DiagnosticLine missing = new MessagingDiagnostics(registry, withBotTokenOnly).lines().get(0);

        assertEquals(DiagnosticLine.Severity.OK, set.severity());
        assertEquals("adapters=whatsapp enabled=1 no-token=whatsapp", missing.summary());
    }

    private static DiagnosticLine line(List<String> adapters, Optional<String> discordToken,
            Optional<String> telegramToken) {
        List<MessagingProvider> providers = adapters.stream().map(MessagingDiagnosticsTest::provider).toList();
        ProviderRegistry registry = mock(ProviderRegistry.class);
        when(registry.activeProviders()).thenReturn(providers);

        Config config = mock(Config.class);
        when(config.getOptionalValue(eq("qlawkus.messaging.discord.bot-token"), eq(String.class)))
                .thenReturn(discordToken);
        when(config.getOptionalValue(eq("qlawkus.messaging.telegram.bot-token"), eq(String.class)))
                .thenReturn(telegramToken);

        return new MessagingDiagnostics(registry, config).lines().get(0);
    }

    private static MessagingProvider provider(String id) {
        MessagingProvider provider = mock(MessagingProvider.class);
        when(provider.providerId()).thenReturn(id);
        return provider;
    }
}
