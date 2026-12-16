package dev.omatheusmesmo.qlawkus.messaging.slack;

import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.MessagingProvider;
import dev.omatheusmesmo.qlawkus.messaging.MessagingResponse;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewQuestionCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCallbacks;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.rest.client.inject.RestClient;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class SlackProviderAdapter implements MessagingProvider {

    @Inject
    SlackConfig config;

    @Inject
    @RestClient
    SlackApiClient apiClient;

    @Inject
    MessagingOrchestrator orchestrator;

    @Inject
    BrandTokens brand;

    @Inject
    SlackSessionThreads sessionThreads;

    @Inject
    MessagingAuthService authService;

    @Override
    public String providerId() {
        return "slack";
    }

    @Override
    public Optional<NativeThreadSessionSupport> nativeThreadSessions() {
        return Optional.of(sessionThreads);
    }

    @Override
    public ChannelCapabilities capabilities() {
        if (buttonsEnabled()) {
            return ChannelCapabilities.of(40000, Feature.NATIVE_THREADS, Feature.BUTTONS, Feature.MESSAGE_EDITING);
        }
        return ChannelCapabilities.of(40000, Feature.NATIVE_THREADS, Feature.MESSAGE_EDITING);
    }

    @Override
    public MessagingFormat supportedFormat() {
        return MessagingFormat.SLACK_MARKDOWN;
    }

    @Override
    public Uni<MessagingResponse> receive(MessagingMessage message) {
        return orchestrator.process(message)
                .replaceWith(new MessagingResponse(message.chatId(), ""));
    }

    @Override
    public Uni<Void> send(String channel, String text) {
        return send(channel, Optional.empty(), text);
    }

    @Override
    public Uni<Void> send(String channel, Optional<String> threadId, String text) {
        return Uni.createFrom()
                .item(() -> {
                    apiClient.postMessage(
                            bearer(),
                            new SlackApiClient.PostMessageRequest(channel, text, threadId.orElse(null), true,
                                    false, false));
                    return null;
                })
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .replaceWithVoid();
    }

    @Override
    public Uni<Optional<String>> sendCard(String channel, MessageCard card) {
        return Uni.createFrom()
                .item(() -> apiClient.postCard(bearer(), new SlackApiClient.CardMessageRequest(channel,
                        SlackCardBlocks.fallbackText(card), SlackCardBlocks.attachments(card, brand, buttonsEnabled()), false, false)))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .map(this::acknowledged)
                .onFailure().recoverWithUni(failure -> {
                    Log.warnf("Slack: card blocks were not accepted, sending the text card error=%s",
                            failure.getMessage());
                    return sendCardText(channel, card);
                });
    }

    @Override
    public Uni<Optional<String>> updateCard(String channel, String messageRef, MessageCard card) {
        return Uni.createFrom()
                .item(() -> apiClient.updateCard(bearer(), new SlackApiClient.ChatUpdateRequest(channel, messageRef,
                        SlackCardBlocks.fallbackText(card), SlackCardBlocks.attachments(card, brand, buttonsEnabled()))))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .map(this::acknowledged)
                .onFailure().recoverWithUni(failure -> {
                    Log.warnf("Slack: card update was not accepted, posting the card again error=%s",
                            failure.getMessage());
                    return sendCard(channel, card);
                });
    }

    /**
     * A press on a card button, already verified by the interactivity endpoint. It becomes the message the
     * pressing user would have typed, and goes through the allowlist and the orchestrator exactly as typed text
     * does; a payload this feature did not create is ignored.
     */
    public Uni<Void> handlePress(SlackInteraction interaction) {
        Optional<MessagingMessage> command = commandOf(interaction);
        if (command.isEmpty()) {
            return Uni.createFrom().voidItem();
        }
        MessagingMessage message = command.get();
        if (!authService.isAuthorized(message)) {
            Log.warnf("Slack: button press rejected userId=%s reason=allowlist", message.userId());
            return Uni.createFrom().voidItem();
        }
        return orchestrator.process(message)
                .onFailure().invoke(failure -> Log.errorf(failure, "Slack: button press failed userId=%s",
                        message.userId()))
                .onFailure().recoverWithNull()
                .replaceWithVoid();
    }

    private Optional<MessagingMessage> commandOf(SlackInteraction interaction) {
        if (interaction == null || !SlackInteraction.TYPE_BLOCK_ACTIONS.equals(interaction.type())
                || interaction.user() == null || interaction.channel() == null || interaction.actions() == null
                || interaction.actions().isEmpty()) {
            return Optional.empty();
        }
        String channel = interaction.channel().id();
        String user = interaction.user().id();
        String data = interaction.actions().get(0).value();
        return ApprovalCallbacks.toCommand(providerId(), channel, user, data)
                .or(() -> CrewQuestionCallbacks.toCommand(providerId(), channel, user, data))
                .or(() -> SessionCallbacks.toCommand(providerId(), channel, user, data));
    }

    private boolean buttonsEnabled() {
        return config.signingSecret().isPresent();
    }

    private Uni<Optional<String>> sendCardText(String channel, MessageCard card) {
        return Uni.createFrom()
                .item(() -> apiClient.postCard(bearer(), new SlackApiClient.CardMessageRequest(channel,
                        SlackCardBlocks.fallbackText(card), List.of(), false, false)))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .map(this::acknowledged);
    }

    private Optional<String> acknowledged(SlackApiClient.ApiResponse response) {
        if (response == null || !response.ok()) {
            throw new IllegalStateException("Slack did not accept the message: "
                    + (response == null ? "no response" : response.error()));
        }
        return Optional.ofNullable(response.ts());
    }

    private String bearer() {
        return "Bearer " + config.botToken();
    }

    public MessagingMessage mapEvent(SlackEvent.InnerEvent event) {
        return sessionThreads.mapEvent(event);
    }
}
