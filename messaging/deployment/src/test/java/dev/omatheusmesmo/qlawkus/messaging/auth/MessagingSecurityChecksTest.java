package dev.omatheusmesmo.qlawkus.messaging.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.messaging.MessagingProvider;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;

class MessagingSecurityChecksTest {

    private static final Map<String, Optional<String>> OPEN = Map.of("discord", Optional.of("1,*"), "telegram",
            Optional.of("123456"));

    @Test
    void aChannelThatAnswersAnyoneIsAFinding() {
        assertEquals(Optional.of("allowed-users.discord=*"), finding(OPEN, "telegram", "discord"));
        assertEquals(Optional.of("allowed-users.discord=* allowed-users.telegram=*"),
                finding(Map.of("discord", Optional.of("*"), "telegram", Optional.of("*")), "telegram", "discord"));
    }

    @Test
    void aListOfIdsOrAChannelThatIsOffIsNot() {
        assertEquals(Optional.empty(), finding(OPEN, "telegram"));
        assertEquals(Optional.empty(), finding(Map.of(), "discord"));
    }

    private static Optional<String> finding(Map<String, Optional<String>> allowed, String... active) {
        MessagingAuthConfig config = mock(MessagingAuthConfig.class);
        when(config.allowedUsers()).thenReturn(allowed);
        List<MessagingProvider> providers = Stream.of(active).map(id -> {
            MessagingProvider provider = mock(MessagingProvider.class);
            when(provider.providerId()).thenReturn(id);
            return provider;
        }).toList();
        ProviderRegistry registry = mock(ProviderRegistry.class);
        when(registry.activeProviders()).thenReturn(providers);
        return new MessagingSecurityChecks(config, registry).checks().getFirst().finding().get();
    }
}
