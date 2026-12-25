package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.smallrye.mutiny.Uni;

class ProviderRegistryTest {

    private ProviderRegistry registry;
    private MessagingConfig config;

    private MessagingProvider provider(String id) {
        MessagingProvider p = Mockito.mock(MessagingProvider.class);
        when(p.providerId()).thenReturn(id);
        when(p.supportedFormat()).thenReturn(MessagingFormat.PLAIN_TEXT);
        when(p.receive(any())).thenReturn(Uni.createFrom().item(new MessagingResponse(id, "ok")));
        when(p.send(any(), any())).thenReturn(Uni.createFrom().voidItem());
        return p;
    }

    private MessagingConfig configWith(Map<String, Boolean> enabled) {
        MessagingConfig cfg = Mockito.mock(MessagingConfig.class);
        Map<String, MessagingConfig.ProviderConfig> providerMap = new java.util.HashMap<>();
        enabled.forEach((id, flag) -> {
            MessagingConfig.ProviderConfig pc = Mockito.mock(MessagingConfig.ProviderConfig.class);
            when(pc.enabled()).thenReturn(flag);
            providerMap.put(id, pc);
        });
        when(cfg.provider()).thenReturn(providerMap);
        return cfg;
    }

    @SuppressWarnings("unchecked")
    private Instance<MessagingProvider> instanceOf(MessagingProvider... providers) {
        Instance<MessagingProvider> inst = Mockito.mock(Instance.class);
        when(inst.iterator()).thenReturn(List.of(providers).iterator());
        return inst;
    }

    @BeforeEach
    void setUp() {
        registry = new ProviderRegistry();
    }

    @Test
    void capabilitiesOf_returnsWhatTheActiveProviderDeclares() {
        MessagingProvider discord = provider("discord");
        ChannelCapabilities declared = ChannelCapabilities.of(2000, ChannelCapabilities.Feature.BUTTONS);
        when(discord.capabilities()).thenReturn(declared);
        registry.providers = instanceOf(discord);
        registry.config = configWith(Map.of("discord", true));
        registry.init();

        assertSame(declared, registry.capabilitiesOf("discord"));
    }

    @Test
    void capabilitiesOf_isNoneForAnUnknownOrDisabledProvider() {
        MessagingProvider discord = provider("discord");
        registry.providers = instanceOf(discord);
        registry.config = configWith(Map.of("discord", false));
        registry.init();

        assertSame(ChannelCapabilities.NONE, registry.capabilitiesOf("discord"));
        assertSame(ChannelCapabilities.NONE, registry.capabilitiesOf("nope"));
        assertSame(ChannelCapabilities.NONE, registry.capabilitiesOf(null));
    }

    @Test
    void init_registersAllEnabledProviders() {
        MessagingProvider telegram = provider("telegram");
        MessagingProvider discord = provider("discord");
        registry.providers = instanceOf(telegram, discord);
        registry.config = configWith(Map.of("telegram", true, "discord", true));

        registry.init();

        assertEquals(2, registry.activeProviders().size());
    }

    @Test
    void init_skipsDisabledProvider() {
        MessagingProvider telegram = provider("telegram");
        MessagingProvider discord = provider("discord");
        registry.providers = instanceOf(telegram, discord);
        registry.config = configWith(Map.of("telegram", true, "discord", false));

        registry.init();

        assertEquals(1, registry.activeProviders().size());
        assertTrue(registry.getProvider("telegram").isPresent());
        assertTrue(registry.getProvider("discord").isEmpty());
    }

    @Test
    void init_noConfigEntry_enablesByDefault() {
        MessagingProvider telegram = provider("telegram");
        registry.providers = instanceOf(telegram);
        registry.config = configWith(Map.of());

        registry.init();

        assertTrue(registry.getProvider("telegram").isPresent());
    }

    @Test
    void getProvider_unknownId_returnsEmpty() {
        registry.providers = instanceOf();
        registry.config = configWith(Map.of());
        registry.init();

        assertTrue(registry.getProvider("unknown").isEmpty());
    }

    @Test
    void activeProviders_isUnmodifiable() {
        registry.providers = instanceOf();
        registry.config = configWith(Map.of());
        registry.init();

        assertThrows(UnsupportedOperationException.class,
                () -> registry.activeProviders().add(provider("x")));
    }

    @Test
    void awaitReady_returnsAtOnceForAProviderThatIsReadyAndForOneThatNeverComes() {
        MessagingProvider ready = provider("telegram");
        when(ready.isReady()).thenReturn(true);
        MessagingProvider never = provider("discord");
        when(never.isReady()).thenReturn(false);
        registry.providers = instanceOf(ready, never);
        registry.config = configWith(Map.of());
        when(registry.config.providerReadyWait()).thenReturn(Duration.ofMillis(300));
        registry.init();

        long start = System.nanoTime();
        assertTrue(registry.awaitReady("telegram"));
        assertFalse(registry.awaitReady("unknown"));
        assertFalse(registry.awaitReady("discord"));

        long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();
        assertTrue(elapsedMs >= 300 && elapsedMs < 3000, "waited " + elapsedMs + " ms for the one that never came");
    }

    @Test
    void awaitReady_waitsForAProviderThatConnectsLate() {
        MessagingProvider late = provider("discord");
        AtomicBoolean connected = new AtomicBoolean();
        when(late.isReady()).thenAnswer(call -> connected.get());
        registry.providers = instanceOf(late);
        registry.config = configWith(Map.of());
        when(registry.config.providerReadyWait()).thenReturn(Duration.ofSeconds(10));
        registry.init();
        Thread connect = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            connected.set(true);
        });

        assertTrue(registry.awaitReady("discord"));
        assertTrue(connected.get());
        connect.interrupt();
    }
}
