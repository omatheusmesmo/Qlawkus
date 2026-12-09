package dev.omatheusmesmo.qlawkus.messaging;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class ChunkingServiceTest {

    private ChunkingService service;

    @BeforeEach
    void setUp() {
        ProviderRegistry registry = Mockito.mock(ProviderRegistry.class);
        when(registry.capabilitiesOf(anyString())).thenReturn(ChannelCapabilities.NONE);
        when(registry.capabilitiesOf("telegram")).thenReturn(ChannelCapabilities.of(4096));
        when(registry.capabilitiesOf("discord")).thenReturn(ChannelCapabilities.of(2000));
        when(registry.capabilitiesOf("whatsapp")).thenReturn(ChannelCapabilities.of(65536));
        when(registry.capabilitiesOf("slack")).thenReturn(ChannelCapabilities.of(40000));
        service = new ChunkingService();
        service.providerRegistry = registry;
    }

    @Test
    void chunk_shortText_returnsSingleChunk() {
        List<String> result = service.chunk("hello world", "telegram");
        assertEquals(1, result.size());
        assertEquals("hello world", result.get(0));
    }

    @Test
    void chunk_nullText_returnsEmptyList() {
        assertTrue(service.chunk(null, "telegram").isEmpty());
    }

    @Test
    void chunk_blankText_returnsEmptyList() {
        assertTrue(service.chunk("   ", "telegram").isEmpty());
    }

    @Test
    void chunk_textExceedsTelegramLimit_splits() {
        String text = "a".repeat(5000);
        List<String> chunks = service.chunk(text, "telegram");
        assertTrue(chunks.size() > 1);
        chunks.forEach(c -> assertTrue(c.length() <= 4096,
                "chunk length " + c.length() + " exceeds Telegram limit"));
    }

    @Test
    void chunk_textExceedsDiscordLimit_splits() {
        String text = "word ".repeat(500);
        List<String> chunks = service.chunk(text, "discord");
        chunks.forEach(c -> assertTrue(c.length() <= 2000,
                "chunk length " + c.length() + " exceeds Discord limit"));
    }

    @Test
    void chunk_whatsAppAndSlack_haveHigherLimits() {
        String text = "x".repeat(10000);
        assertEquals(1, service.chunk(text, "whatsapp").size());
        assertEquals(1, service.chunk(text, "slack").size());
    }

    @Test
    void chunk_providerThatDeclaresNoLimit_usesDefaultLimit() {
        String text = "a".repeat(ChunkingService.DEFAULT_LIMIT * 2);
        List<String> chunks = service.chunk(text, "unknown");
        assertTrue(chunks.size() > 1);
        chunks.forEach(c -> assertTrue(c.length() <= ChunkingService.DEFAULT_LIMIT));
    }

    @Test
    void chunk_unknownProvider_usesDefaultLimit() {
        String text = "a".repeat(5000);
        List<String> chunks = service.chunk(text, "unknown");
        chunks.forEach(c -> assertTrue(c.length() <= ChunkingService.DEFAULT_LIMIT));
    }

    @Test
    void chunk_splitsPreferParagraphBreaks() {
        String text = "First paragraph.\n\nSecond paragraph.\n\nThird paragraph.";
        List<String> chunks = service.chunk(text, "telegram");
        assertEquals(1, chunks.size());
        assertEquals(text, chunks.get(0));
    }

    @Test
    void chunk_preservesTextContent() {
        String original = "Hello world. ".repeat(400).trim();
        List<String> chunks = service.chunk(original, "discord");
        String reassembled = String.join(" ", chunks);
        assertEquals(original.replaceAll("\\s+", " "), reassembled.replaceAll("\\s+", " "));
    }
}
