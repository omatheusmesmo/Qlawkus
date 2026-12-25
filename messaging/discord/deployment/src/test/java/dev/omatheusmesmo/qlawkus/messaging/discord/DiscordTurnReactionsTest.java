package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import dev.omatheusmesmo.qlawkus.messaging.TurnOutcome;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.emoji.Emoji;
import discord4j.core.object.entity.Message;
import discord4j.discordjson.json.ApplicationEmojiDataList;
import discord4j.discordjson.json.EmojiData;
import discord4j.rest.RestClient;
import discord4j.rest.service.EmojiService;
import reactor.core.publisher.Mono;

class DiscordTurnReactionsTest {

    private static final Duration LATER = Duration.ofSeconds(30);
    private static final Emoji WAITING = Emoji.custom(Snowflake.of(104L), "qlawkus_waiting", false);
    private static final Emoji WORKING = Emoji.custom(Snowflake.of(100L), "qlawkus_working", false);
    private static final Emoji DONE = Emoji.custom(Snowflake.of(101L), "qlawkus_done", false);
    private static final Emoji FAILED = Emoji.custom(Snowflake.of(103L), "qlawkus_failed", false);

    private Message message;
    private DiscordAppEmojis brand;

    @BeforeEach
    void setUp() {
        message = mock(Message.class);
        when(message.addReaction(any())).thenReturn(Mono.empty());
        when(message.removeSelfReaction(any())).thenReturn(Mono.empty());
        brand = new DiscordAppEmojis();
        sync(brand, Mono.just(ApplicationEmojiDataList.builder().items(List.of(
                emoji("qlawkus_working", 100), emoji("qlawkus_done", 101), emoji("qlawkus_needs_you", 102),
                emoji("qlawkus_failed", 103), emoji("qlawkus_waiting", 104))).build()));
    }

    @Test
    void anAnsweredTurnGoesFromTheWaitingMarkToTheDoneMarkWhichStays() {
        DiscordTurnReactions reactions = DiscordTurnReactions.start(message, brand, LATER);

        reactions.finish(TurnOutcome.ANSWERED);

        InOrder order = inOrder(message);
        order.verify(message).addReaction(WAITING);
        order.verify(message).addReaction(DONE);
        order.verify(message).removeSelfReaction(WAITING);
        verify(message, never()).removeSelfReaction(DONE);
    }

    @Test
    void aTurnPastTheDelayShowsTheWorkingMarkInBetween() {
        DiscordTurnReactions reactions = DiscordTurnReactions.start(message, brand, Duration.ofMillis(50));
        verify(message, timeout(2_000)).removeSelfReaction(WAITING);

        reactions.finish(TurnOutcome.ANSWERED);

        InOrder order = inOrder(message);
        order.verify(message).addReaction(WAITING);
        order.verify(message).addReaction(WORKING);
        order.verify(message).removeSelfReaction(WAITING);
        order.verify(message).addReaction(DONE);
        order.verify(message).removeSelfReaction(WORKING);
    }

    @Test
    void aQuickTurnNeverShowsTheWorkingMark() {
        DiscordTurnReactions reactions = DiscordTurnReactions.start(message, brand, Duration.ofMillis(200));

        reactions.finish(TurnOutcome.ANSWERED);

        verify(message, after(500).never()).addReaction(WORKING);
    }

    @Test
    void aTurnWhoseAgentFailedEndsWithTheFailedMark() {
        DiscordTurnReactions reactions = DiscordTurnReactions.start(message, brand, LATER);

        reactions.finish(TurnOutcome.FAILED);

        verify(message).addReaction(FAILED);
        verify(message).removeSelfReaction(WAITING);
        verify(message, never()).addReaction(DONE);
    }

    @Test
    void aReplyThatCouldNotBeDeliveredEndsWithTheFailedMark() {
        DiscordTurnReactions reactions = DiscordTurnReactions.start(message, brand, LATER);

        reactions.finish(null);

        verify(message).addReaction(FAILED);
        verify(message, never()).addReaction(DONE);
    }

    @Test
    void anIgnoredMessageLosesItsReactionAndGetsNoMark() {
        DiscordTurnReactions reactions = DiscordTurnReactions.start(message, brand, LATER);

        reactions.finish(TurnOutcome.IGNORED);

        verify(message).removeSelfReaction(WAITING);
        verify(message, never()).addReaction(DONE);
        verify(message, never()).addReaction(FAILED);
    }

    @Test
    void withoutTheBrandMarksTheTurnUsesUnicodeAndAFailureOnlyLosesItsReaction() {
        DiscordAppEmojis unsynced = new DiscordAppEmojis();

        DiscordTurnReactions.start(message, unsynced, LATER).finish(TurnOutcome.ANSWERED);
        DiscordTurnReactions.start(message, unsynced, LATER).finish(TurnOutcome.FAILED);

        verify(message, times(2)).addReaction(Emoji.unicode("👀"));
        verify(message).addReaction(Emoji.unicode("✅"));
        verify(message, times(2)).removeSelfReaction(Emoji.unicode("👀"));
        verify(message, times(3)).addReaction(any());
    }

    @Test
    void aRefusedReactionNeitherThrowsNorStopsTheNextOne() {
        when(message.addReaction(WAITING)).thenReturn(Mono.error(new IOException("Missing Permissions")));

        DiscordTurnReactions.start(message, brand, LATER).finish(TurnOutcome.ANSWERED);

        verify(message).addReaction(DONE);
    }

    private static void sync(DiscordAppEmojis brand, Mono<ApplicationEmojiDataList> existing) {
        GatewayDiscordClient gateway = mock(GatewayDiscordClient.class);
        RestClient rest = mock(RestClient.class);
        EmojiService emojis = mock(EmojiService.class);
        when(gateway.getRestClient()).thenReturn(rest);
        when(rest.getEmojiService()).thenReturn(emojis);
        when(emojis.getApplicationEmojis(4242L)).thenReturn(existing);
        brand.sync(gateway, "4242");
    }

    private static EmojiData emoji(String name, long id) {
        return EmojiData.builder().id(id).name(name).build();
    }
}
