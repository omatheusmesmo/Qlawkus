package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.emoji.Emoji;
import discord4j.discordjson.json.ApplicationEmojiCreateRequest;
import discord4j.discordjson.json.ApplicationEmojiDataList;
import discord4j.discordjson.json.EmojiData;
import discord4j.rest.RestClient;
import discord4j.rest.service.EmojiService;
import reactor.core.publisher.Mono;

class DiscordAppEmojisTest {

    private static final long APP_ID = 4242L;
    private static final String APP = "4242";
    private static final String PNG_PREFIX = "data:image/png;base64,";
    private static final long MAX_IMAGE_BYTES = 256 * 1024;
    private static final List<String> NAMES = List.of(
            "qlawkus_working", "qlawkus_done", "qlawkus_needs_you", "qlawkus_failed", "qlawkus_waiting");

    private GatewayDiscordClient gateway;
    private EmojiService emojis;
    private DiscordAppEmojis appEmojis;

    @BeforeEach
    void setUp() {
        gateway = Mockito.mock(GatewayDiscordClient.class);
        RestClient rest = Mockito.mock(RestClient.class);
        emojis = Mockito.mock(EmojiService.class);
        when(gateway.getRestClient()).thenReturn(rest);
        when(rest.getEmojiService()).thenReturn(emojis);
        appEmojis = new DiscordAppEmojis();
    }

    @Test
    void missingMarksAreUploadedByNameAsPngDataUris() {
        when(emojis.getApplicationEmojis(APP_ID)).thenReturn(Mono.just(list()));
        when(emojis.createApplicationEmoji(eq(APP_ID), any(ApplicationEmojiCreateRequest.class)))
                .thenAnswer(invocation -> Mono.just(uploaded(invocation.getArgument(1))));

        appEmojis.sync(gateway, APP);

        var captor = ArgumentCaptor.forClass(ApplicationEmojiCreateRequest.class);
        verify(emojis, times(NAMES.size())).createApplicationEmoji(eq(APP_ID), captor.capture());
        assertEquals(NAMES, captor.getAllValues().stream().map(ApplicationEmojiCreateRequest::name).toList());
        captor.getAllValues().forEach(request -> assertPng(request.image()));
        assertEquals("<:qlawkus_working:100> **Working**", appEmojis.decorate("◐ **Working**"));
        assertEquals("<:qlawkus_failed:103> **Failed**", appEmojis.decorate("✕ **Failed**"));
    }

    @Test
    void aSecondStartWithEveryNamePresentMakesNoUploadCall() {
        when(emojis.getApplicationEmojis(APP_ID)).thenReturn(Mono.just(listWithEveryName()));

        appEmojis.sync(gateway, APP);

        verify(emojis, never()).createApplicationEmoji(anyLong(), any());
        assertEquals("<:qlawkus_done:101> **Done**", appEmojis.decorate("● **Done**"));
    }

    @Test
    void aFailedListLeavesEveryMarkOnItsFallbackAndUploadsNothing() {
        when(emojis.getApplicationEmojis(APP_ID)).thenReturn(Mono.error(new IOException("connection reset")));

        appEmojis.sync(gateway, APP);

        verify(emojis, never()).createApplicationEmoji(anyLong(), any());
        assertEquals("◐ **Working**", appEmojis.decorate("◐ **Working**"));
    }

    @Test
    void aFailedUploadFallsBackForThatMarkAndTheOthersStillArrive() {
        when(emojis.getApplicationEmojis(APP_ID)).thenReturn(Mono.just(list()));
        when(emojis.createApplicationEmoji(eq(APP_ID), any(ApplicationEmojiCreateRequest.class)))
                .thenAnswer(invocation -> {
                    ApplicationEmojiCreateRequest request = invocation.getArgument(1);
                    return "qlawkus_failed".equals(request.name())
                            ? Mono.error(new IOException("upload refused"))
                            : Mono.just(uploaded(request));
                });

        appEmojis.sync(gateway, APP);

        verify(emojis, times(NAMES.size())).createApplicationEmoji(eq(APP_ID), any(ApplicationEmojiCreateRequest.class));
        assertEquals("✕ **Failed**", appEmojis.decorate("✕ **Failed**"));
        assertEquals("<:qlawkus_working:100> **Working**", appEmojis.decorate("◐ **Working**"));
    }

    @Test
    void anUploadedMarkIsAlsoAReactionEmojiAndAMissingOneIsNot() {
        when(emojis.getApplicationEmojis(APP_ID)).thenReturn(Mono.just(list()));
        when(emojis.createApplicationEmoji(eq(APP_ID), any(ApplicationEmojiCreateRequest.class)))
                .thenAnswer(invocation -> {
                    ApplicationEmojiCreateRequest request = invocation.getArgument(1);
                    return "qlawkus_failed".equals(request.name())
                            ? Mono.error(new IOException("upload refused"))
                            : Mono.just(uploaded(request));
                });

        appEmojis.sync(gateway, APP);

        assertEquals(Optional.of(Emoji.custom(Snowflake.of(104L), "qlawkus_waiting", false)),
                appEmojis.reaction(BrandMarks.WAITING));
        assertEquals(Optional.empty(), appEmojis.reaction(BrandMarks.FAILED));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   ", "not-a-number" })
    void noUsableApplicationIdSkipsTheSyncWithoutCallingDiscord(String applicationId) {
        appEmojis.sync(gateway, applicationId);

        verifyNoInteractions(gateway);
        assertEquals("◐ **Working**", appEmojis.decorate("◐ **Working**"));
    }

    @Test
    void decorateReplacesOnlyALeadingMarkFollowedByASpace() {
        when(emojis.getApplicationEmojis(APP_ID)).thenReturn(Mono.just(listWithEveryName()));
        appEmojis.sync(gateway, APP);

        assertEquals("Reply ◐ later", appEmojis.decorate("Reply ◐ later"));
        assertEquals("◐", appEmojis.decorate("◐"));
        assertEquals("◐x", appEmojis.decorate("◐x"));
    }

    private static void assertPng(String image) {
        assertTrue(image.startsWith(PNG_PREFIX), image);
        byte[] bytes = Base64.getDecoder().decode(image.substring(PNG_PREFIX.length()));
        assertTrue(bytes.length <= MAX_IMAGE_BYTES, "image is " + bytes.length + " bytes");
        assertEquals(0x89, bytes[0] & 0xFF);
        assertEquals('P', bytes[1]);
        assertEquals('N', bytes[2]);
        assertEquals('G', bytes[3]);
    }

    private static ApplicationEmojiDataList list() {
        return ApplicationEmojiDataList.builder().build();
    }

    private static ApplicationEmojiDataList listWithEveryName() {
        return ApplicationEmojiDataList.builder()
                .items(NAMES.stream().map(name -> emoji(name, 100 + NAMES.indexOf(name))).toList())
                .build();
    }

    private static EmojiData uploaded(ApplicationEmojiCreateRequest request) {
        return emoji(request.name(), 100 + NAMES.indexOf(request.name()));
    }

    private static EmojiData emoji(String name, long id) {
        return EmojiData.builder().id(id).name(name).build();
    }
}
