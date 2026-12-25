package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.messaging.MediaDownloader;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import discord4j.common.util.Snowflake;
import discord4j.core.event.domain.interaction.ChatInputAutoCompleteEvent;
import discord4j.core.event.domain.interaction.ChatInputInteractionEvent;
import discord4j.core.event.domain.interaction.InteractionCreateEvent;
import discord4j.core.object.command.ApplicationCommandInteractionOption;
import discord4j.core.object.command.ApplicationCommandInteractionOptionValue;
import discord4j.core.object.command.Interaction;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.User;
import discord4j.core.spec.InteractionApplicationCommandCallbackSpec;
import discord4j.core.spec.InteractionCallbackSpec;
import discord4j.core.spec.InteractionReplyEditSpec;
import discord4j.discordjson.json.ApplicationCommandOptionChoiceData;
import io.smallrye.mutiny.Uni;
import reactor.core.publisher.Mono;

class DiscordSlashInteractionTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final BrandTokens BRAND = new BrandTokens("Qlawkus", "#F5821F", "#43A35F", "#C0392B",
            Optional.empty(), "Your own agent, on your own machine.");

    private MessagingOrchestrator orchestrator;
    private DiscordSlashCommands commands;
    private MessagingAuthService auth;
    private DiscordProviderAdapter adapter;

    @BeforeEach
    void setUp() {
        orchestrator = mock(MessagingOrchestrator.class);
        commands = mock(DiscordSlashCommands.class);
        auth = mock(MessagingAuthService.class);
        adapter = new DiscordProviderAdapter(mock(DiscordConfig.class), mock(MediaDownloader.class), orchestrator,
                mock(DiscordSlashCommandRegistrar.class), auth, BRAND, mock(DiscordPresence.class), commands,
                mock(DiscordAppEmojis.class), DiscordTestSessions.crewSessions(new InMemorySessionStore()),
                DiscordTestSessions.taskThreads(new InMemorySessionStore()));
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void aSlashApproveHandsTheOrchestratorThePlainApproveCommandAndNothingElse() {
        MessagingMessage plain = MessagingMessage.text("discord", "9", "7", "/approve " + ID);
        when(commands.decision("approve", ID, "9", "7"))
                .thenReturn(new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.DECIDE, plain));
        ChatInputInteractionEvent event = decisionEvent("approve", ID);

        adapter.handleDecisionCommand(event, "approve").block();

        ArgumentCaptor<MessagingMessage> sent = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(sent.capture());
        assertEquals("/approve " + ID, sent.getValue().text());
        assertEquals("7", sent.getValue().userId());
        verify(event).deferReply(any(InteractionCallbackSpec.class));
        verify(event).editReply(any(InteractionReplyEditSpec.class));
    }

    @Test
    void aRejectedSlashCommandIsAnsweredPrivatelyAndNeverReachesTheOrchestrator() {
        when(commands.decision("approve", ID, "9", "666"))
                .thenReturn(new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.REJECT, null));
        ChatInputInteractionEvent event = decisionEvent("approve", ID, "666");

        adapter.handleDecisionCommand(event, "approve").block();

        ArgumentCaptor<InteractionApplicationCommandCallbackSpec> reply = ArgumentCaptor
                .forClass(InteractionApplicationCommandCallbackSpec.class);
        verify(event).reply(reply.capture());
        assertEquals("Not authorized.", reply.getValue().content().get());
        assertTrue(reply.getValue().ephemeral().get());
        verify(orchestrator, never()).process(any());
    }

    @Test
    void aMalformedIdGetsUsageAndNeverReachesTheOrchestrator() {
        when(commands.decision("deny", "bad", "9", "7"))
                .thenReturn(new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.IGNORE, null));
        ChatInputInteractionEvent event = decisionEvent("deny", "bad");

        adapter.handleDecisionCommand(event, "deny").block();

        verify(event).reply(any(InteractionApplicationCommandCallbackSpec.class));
        verify(orchestrator, never()).process(any());
    }

    @Test
    void crewStatusRunsAsAnOrdinaryTurn() {
        MessagingMessage turn = MessagingMessage.text("discord", "9", "7", "ask about crews");
        when(commands.crewStatus("9", "7"))
                .thenReturn(new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.DECIDE, turn));
        ChatInputInteractionEvent event = mock(ChatInputInteractionEvent.class);
        identify(event, "9", "7");
        ApplicationCommandInteractionOption status = mock(ApplicationCommandInteractionOption.class);
        when(status.getName()).thenReturn("status");
        when(event.getOptions()).thenReturn(List.of(status));
        when(event.deferReply(any(InteractionCallbackSpec.class))).thenReturn(Mono.empty());
        when(event.editReply(any(InteractionReplyEditSpec.class))).thenReturn(Mono.<Message> empty());

        adapter.handleCrewCommand(event).block();

        verify(orchestrator).process(turn);
    }

    @Test
    void autocompleteRespondsWithWhatTheCommandsOfferForThatUserAndChannel() {
        ApplicationCommandOptionChoiceData choice = ApplicationCommandOptionChoiceData.builder()
                .name("shell: ls").value(ID).build();
        when(commands.suggestions("01", "9", "7")).thenReturn(List.of(choice));
        ChatInputAutoCompleteEvent event = mock(ChatInputAutoCompleteEvent.class);
        identify(event, "9", "7");
        when(event.getCommandName()).thenReturn("approve");
        ApplicationCommandInteractionOption focused = option("01");
        when(event.getFocusedOption()).thenReturn(focused);
        when(event.respondWithSuggestions(any())).thenReturn(Mono.empty());

        adapter.handleAutoComplete(event).block();

        verify(event).respondWithSuggestions(List.of(choice));
    }

    @Test
    void autocompleteForAnotherCommandOrAnotherOptionOffersNothing() {
        ChatInputAutoCompleteEvent event = mock(ChatInputAutoCompleteEvent.class);
        identify(event, "9", "7");
        when(event.getCommandName()).thenReturn("qlawkus");
        ApplicationCommandInteractionOption other = option("x");
        when(event.getFocusedOption()).thenReturn(other);
        when(event.respondWithSuggestions(any())).thenReturn(Mono.empty());

        adapter.handleAutoComplete(event).block();

        verify(commands, never()).suggestions(any(), any(), any());
        verify(event).respondWithSuggestions(List.of());
    }

    private ChatInputInteractionEvent decisionEvent(String verb, String id) {
        return decisionEvent(verb, id, "7");
    }

    private ChatInputInteractionEvent decisionEvent(String verb, String id, String userId) {
        ChatInputInteractionEvent event = mock(ChatInputInteractionEvent.class);
        when(event.getCommandName()).thenReturn(verb);
        ApplicationCommandInteractionOption idOption = option(id);
        when(event.getOption("id")).thenReturn(Optional.of(idOption));
        identify(event, "9", userId);
        when(event.deferReply(any(InteractionCallbackSpec.class))).thenReturn(Mono.empty());
        when(event.reply(any(InteractionApplicationCommandCallbackSpec.class))).thenReturn(Mono.empty());
        when(event.editReply(any(InteractionReplyEditSpec.class))).thenReturn(Mono.<Message> empty());
        return event;
    }

    private static ApplicationCommandInteractionOption option(String value) {
        ApplicationCommandInteractionOption option = mock(ApplicationCommandInteractionOption.class);
        ApplicationCommandInteractionOptionValue optionValue = mock(ApplicationCommandInteractionOptionValue.class);
        when(optionValue.asString()).thenReturn(value);
        when(option.getValue()).thenReturn(Optional.of(optionValue));
        when(option.getName()).thenReturn("id");
        return option;
    }

    private static void identify(InteractionCreateEvent event, String channelId,
            String userId) {
        Interaction interaction = mock(Interaction.class);
        User user = mock(User.class);
        when(event.getInteraction()).thenReturn(interaction);
        when(interaction.getUser()).thenReturn(user);
        when(user.getId()).thenReturn(Snowflake.of(userId));
        when(interaction.getChannelId()).thenReturn(Snowflake.of(channelId));
    }
}
