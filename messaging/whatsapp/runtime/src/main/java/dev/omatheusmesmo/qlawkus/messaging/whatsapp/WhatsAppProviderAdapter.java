package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.rest.client.inject.RestClient;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.MessagingProvider;
import dev.omatheusmesmo.qlawkus.messaging.MessagingResponse;
import dev.omatheusmesmo.qlawkus.messaging.SentMessage;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewQuestionCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCallbacks;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;

@ApplicationScoped
public class WhatsAppProviderAdapter implements MessagingProvider {

    private final WhatsAppConfig config;
    private final WhatsAppApiClient apiClient;
    private final MessagingOrchestrator orchestrator;

    @Inject
    public WhatsAppProviderAdapter(WhatsAppConfig config, @RestClient WhatsAppApiClient apiClient,
            MessagingOrchestrator orchestrator) {
        this.config = config;
        this.apiClient = apiClient;
        this.orchestrator = orchestrator;
    }

    @Override
    public String providerId() {
        return "whatsapp";
    }

    @Override
    public ChannelCapabilities capabilities() {
        return ChannelCapabilities.of(65536, 10, Feature.BUTTONS);
    }

    @Override
    public MessagingFormat supportedFormat() {
        return MessagingFormat.WHATSAPP_HTML;
    }

    @Override
    public Uni<MessagingResponse> receive(MessagingMessage message) {
        return orchestrator.process(message)
                .replaceWith(new MessagingResponse(message.chatId(), ""));
    }

    @Override
    public Uni<Void> send(String to, String text) {
        return sendText(to, Optional.empty(), text).replaceWithVoid();
    }

    @Override
    public Uni<Optional<SentMessage>> sendText(String to, Optional<String> threadId, String text) {
        return Uni.createFrom()
                .item(() -> Optional.ofNullable(apiClient.sendMessage(config.phoneNumberId(), bearer(),
                        WhatsAppApiClient.SendMessageRequest.textTo(to, text)))
                        .map(WhatsAppApiClient.SendMessageResponse::messages)
                        .flatMap(messages -> messages.stream().findFirst())
                        .map(message -> new SentMessage(to, message.id())))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    /** A thumb on a message. Meta sends no emoji when a reaction is taken away, so any rating is taken with it. */
    public Uni<Void> handleReaction(WhatsAppEvent.Message message) {
        WhatsAppEvent.Reaction reaction = message.reaction();
        if (reaction == null || reaction.messageId() == null) {
            return Uni.createFrom().voidItem();
        }
        Optional<Rating> rating = ReplyReaction.ratingOf(reaction.emoji());
        boolean taken = reaction.emoji() == null || reaction.emoji().isEmpty();
        return rating.isEmpty() && !taken
                ? Uni.createFrom().voidItem()
                : orchestrator.react(new ReplyReaction(providerId(), message.from(), message.from(), reaction.messageId(),
                        rating, Optional.empty()));
    }

    /**
     * Sends the card as reply buttons or a list. When Meta refuses the interactive message, the text card with
     * its commands is sent instead, so a request is never left without a way to decide.
     */
    @Override
    public Uni<Optional<String>> sendCard(String to, MessageCard card) {
        Optional<WhatsAppApiClient.Interactive> interactive = WhatsAppCardMessages.interactive(card);
        if (interactive.isEmpty()) {
            return sendCardText(to, card);
        }
        return Uni.createFrom()
                .item(() -> {
                    apiClient.sendMessage(
                            config.phoneNumberId(),
                            bearer(),
                            WhatsAppApiClient.SendMessageRequest.interactiveTo(to, interactive.get()));
                    return Optional.<String> empty();
                })
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onFailure().recoverWithUni(failure -> {
                    Log.warnf("WhatsApp: card buttons were not accepted, sending the text card error=%s",
                            failure.getClass().getSimpleName());
                    return sendCardText(to, card);
                });
    }

    /**
     * WhatsApp cannot edit a sent message, so only a final state is announced, as one headline. Progress is not
     * sent: the chat would fill with it.
     */
    @Override
    public Uni<Optional<String>> updateCard(String to, String messageRef, MessageCard card) {
        if (!WhatsAppCardMessages.isFinal(card.state())) {
            return Uni.createFrom().item(Optional.<String> empty());
        }
        return send(to, WhatsAppCardMessages.headline(card)).replaceWith(Optional.<String> empty());
    }

    /**
     * Dispatch an approval, crew or session control as the sender's typed command. The orchestrator
     * applies the allowlist. Unknown buttons and list rows are ignored.
     */
    public Uni<Void> handleButtonReply(WhatsAppEvent.Message message) {
        Optional<MessagingMessage> command = Optional.ofNullable(message.interactive())
                .flatMap(WhatsAppEvent.InteractiveReply::replyId)
                .flatMap(payload -> ApprovalCallbacks.toCommand("whatsapp", message.from(), message.from(), payload)
                        .or(() -> CrewQuestionCallbacks.toCommand("whatsapp", message.from(), message.from(), payload))
                        .or(() -> SessionCallbacks.toCommand("whatsapp", message.from(), message.from(), payload)));
        return command.map(orchestrator::process).orElseGet(() -> Uni.createFrom().voidItem());
    }

    private Uni<Optional<String>> sendCardText(String to, MessageCard card) {
        return send(to, CardTextRenderer.render(card, supportedFormat())).replaceWith(Optional.<String> empty());
    }

    private String bearer() {
        return "Bearer " + config.accessToken();
    }

    public MessagingMessage mapEvent(WhatsAppEvent.Message message) {
        String from = message.from();
        String text = message.text() != null ? message.text().body() : "";
        Optional<byte[]> audio = Optional.empty();
        return new MessagingMessage("whatsapp", from, from, text, audio);
    }
}
