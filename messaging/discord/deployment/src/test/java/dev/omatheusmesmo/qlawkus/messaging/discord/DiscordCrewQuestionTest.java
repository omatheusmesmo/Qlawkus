package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.MediaDownloader;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewQuestionCallbacks;
import discord4j.common.util.Snowflake;
import discord4j.core.event.domain.interaction.ButtonInteractionEvent;
import discord4j.core.event.domain.interaction.ChatInputInteractionEvent;
import discord4j.core.object.MessageReference;
import discord4j.core.object.command.ApplicationCommandInteractionOption;
import discord4j.core.object.command.ApplicationCommandInteractionOptionValue;
import discord4j.core.object.command.Interaction;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.User;
import discord4j.core.spec.InteractionApplicationCommandCallbackReplyMono;
import discord4j.core.spec.InteractionCallbackSpec;
import discord4j.core.spec.InteractionCallbackSpecDeferEditMono;
import discord4j.core.spec.InteractionReplyEditSpec;
import discord4j.discordjson.json.ComponentData;
import io.smallrye.mutiny.Uni;
import reactor.core.publisher.Mono;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DiscordCrewQuestionTest {

    private static final String QID = "0123456789abcdef";
    private static final BrandTokens BRAND = new BrandTokens("Qlawkus", "#F5821F", "#43A35F", "#C0392B",
            Optional.empty(), "Your own agent, on your own machine.");

    private MessagingOrchestrator orchestrator;
    private MessagingAuthService auth;
    private DiscordCrewSessions sessions;
    private DiscordProviderAdapter adapter;

    @BeforeEach
    void setUp() {
        orchestrator = mock(MessagingOrchestrator.class);
        auth = mock(MessagingAuthService.class);
        sessions = new DiscordCrewSessions(new InMemorySessionStore());
        InMemorySessionStore store = new InMemorySessionStore();
        adapter = new DiscordProviderAdapter(mock(DiscordConfig.class), mock(MediaDownloader.class),
                orchestrator, mock(DiscordSlashCommandRegistrar.class), auth, BRAND,
                mock(DiscordPresence.class), new DiscordSlashCommands(null, auth), new DiscordAppEmojis(), sessions,
                DiscordTestSessions.taskThreads(store));
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void qcButtonPayloadFitsLimitAndRoutesOwnerPressWithoutCallingModel() {
        String payload = CrewQuestionCallbacks.payload(QID, 0);
        assertEquals("qc:" + QID + ":0", payload);
        assertTrue(payload.length() <= 64);

        ComponentData row = DiscordApprovalButtons.componentRow(List.of(
                new CardAction("repo-a", payload, "/answer " + QID + " repo-a", CardTone.NEUTRAL)));
        assertEquals(payload, row.components().get().getFirst().customId().get());

        when(auth.isAuthorized(any())).thenReturn(true);
        ButtonInteractionEvent event = mock(ButtonInteractionEvent.class);
        when(event.getCustomId()).thenReturn(payload);
        InteractionCallbackSpecDeferEditMono defer = mock(InteractionCallbackSpecDeferEditMono.class);
        when(defer.then(any(Mono.class))).thenAnswer(inv -> inv.getArgument(0));
        when(event.deferEdit()).thenReturn(defer);
        Interaction interaction = mock(Interaction.class);
        User user = mock(User.class);
        when(event.getInteraction()).thenReturn(interaction);
        when(interaction.getUser()).thenReturn(user);
        when(user.getId()).thenReturn(Snowflake.of(7L));
        when(interaction.getChannelId()).thenReturn(Snowflake.of(9L));

        adapter.handleApprovalButton(event).block();

        ArgumentCaptor<MessagingMessage> command = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(command.capture());
        assertEquals("/qc " + QID + " 0", command.getValue().text());
    }

    @Test
    void qcButtonPressByNonOwnerIsRejectedAndDoesNotCallOrchestrator() {
        when(auth.isAuthorized(any())).thenReturn(false);
        ButtonInteractionEvent event = mock(ButtonInteractionEvent.class);
        when(event.getCustomId()).thenReturn(CrewQuestionCallbacks.payload(QID, 1));
        Interaction interaction = mock(Interaction.class);
        User user = mock(User.class);
        when(event.getInteraction()).thenReturn(interaction);
        when(interaction.getUser()).thenReturn(user);
        when(user.getId()).thenReturn(Snowflake.of(666L));
        when(interaction.getChannelId()).thenReturn(Snowflake.of(9L));
        when(event.reply("Not authorized.")).thenReturn(mock(InteractionApplicationCommandCallbackReplyMono.class));

        adapter.handleApprovalButton(event);

        verify(orchestrator, never()).process(any());
    }

    @Test
    void mapsMessageReferenceToReplyToMessageIdInsideCrewThreadAndLeavesNonReplyNull() {
        sessions.remember("fedcba9876543210",
                new DiscordCrewSessions.CrewPlace("100", "200", Optional.of("300")));

        Message replyMsg = mockMessage("300", "7", "use repo-a", Optional.of(Snowflake.of("555")));
        MessagingMessage mappedReply = adapter.mapMessage(replyMsg);
        assertEquals("555", mappedReply.replyToMessageId());
        assertEquals("100", mappedReply.chatId());
        assertEquals("300", mappedReply.replyChatId());

        Message plainMsg = mockMessage("300", "7", "status?", Optional.empty());
        MessagingMessage mappedPlain = adapter.mapMessage(plainMsg);
        assertNull(mappedPlain.replyToMessageId());
    }

    @Test
    void noteSlashCommandRoutesThroughOrchestratorWithoutCoordinatorModel() {
        when(auth.isAuthorized(any())).thenReturn(true);
        ChatInputInteractionEvent event = mock(ChatInputInteractionEvent.class);
        Interaction interaction = mock(Interaction.class);
        User user = mock(User.class);
        when(event.getInteraction()).thenReturn(interaction);
        when(interaction.getUser()).thenReturn(user);
        when(user.getId()).thenReturn(Snowflake.of(7L));
        when(interaction.getChannelId()).thenReturn(Snowflake.of(9L));
        Optional<ApplicationCommandInteractionOption> crewOpt = option("fedcba9876543210");
        Optional<ApplicationCommandInteractionOption> workerOpt = option("research");
        Optional<ApplicationCommandInteractionOption> textOpt = option("skip archived");
        when(event.getOption("crew")).thenReturn(crewOpt);
        when(event.getOption("worker")).thenReturn(workerOpt);
        when(event.getOption("text")).thenReturn(textOpt);
        when(event.deferReply(any(InteractionCallbackSpec.class))).thenReturn(Mono.empty());
        when(event.editReply(any(InteractionReplyEditSpec.class))).thenReturn(Mono.empty());

        adapter.handleNoteCommand(event).block();

        ArgumentCaptor<MessagingMessage> command = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(command.capture());
        assertEquals("/note fedcba9876543210 research skip archived", command.getValue().text());
    }

    private static Optional<ApplicationCommandInteractionOption> option(String value) {
        ApplicationCommandInteractionOption opt = mock(ApplicationCommandInteractionOption.class);
        ApplicationCommandInteractionOptionValue val = mock(ApplicationCommandInteractionOptionValue.class);
        when(val.asString()).thenReturn(value);
        when(opt.getValue()).thenReturn(Optional.of(val));
        return Optional.of(opt);
    }

    private static Message mockMessage(String channelId, String userId, String content, Optional<Snowflake> refId) {
        Message msg = mock(Message.class);
        User author = mock(User.class);
        when(author.getId()).thenReturn(Snowflake.of(userId));
        when(msg.getAuthor()).thenReturn(Optional.of(author));
        when(msg.getChannelId()).thenReturn(Snowflake.of(channelId));
        when(msg.getContent()).thenReturn(content);
        when(msg.getAttachments()).thenReturn(List.of());
        if (refId.isPresent()) {
            MessageReference ref = mock(MessageReference.class);
            when(ref.getMessageId()).thenReturn(refId);
            when(msg.getMessageReference()).thenReturn(Optional.of(ref));
        } else {
            when(msg.getMessageReference()).thenReturn(Optional.empty());
        }
        return msg;
    }
}
