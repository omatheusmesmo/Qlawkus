package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.PreModelHandler;

/**
 * Takes the address the owner pastes into a chat after Google's consent screen, so authorization works
 * from a phone or any machine that cannot open the redirect. {@code PreModelHandlers}
 * asks it before every model call: a claimed message is answered here with the outcome and never reaches
 * the model, the chat history, a fact, a journal or a log line.
 *
 * <p>
 * Only an address on the configured redirect path that carries a {@code code}, {@code state} or
 * {@code error} parameter is claimed, whether or not a client is configured, because the code must not
 * reach the model either way. Validation and the exchange are {@link GoogleAuthorizationService}.
 *
 * <p>
 * An address that is spent is answered with a new link while Google is not connected. The model is not part
 * of this answer, and when it is asked for a link later it may repeat the old one from the conversation.
 */
@ApplicationScoped
public class GooglePasteHandler implements PreModelHandler {

    private static final String CHANNEL = "chat";
    private static final String ALREADY_CONNECTED = "That address expired or was already used. Google is already connected, "
            + "so there is nothing left to do.";

    private final GoogleAuthConfig config;
    private final GoogleAuthorizationService authorization;
    private final GoogleAuthorizationUrls urls;
    private final GoogleAuthDeliveryContext delivery;
    private final CredentialVaultService vault;

    @Inject
    public GooglePasteHandler(GoogleAuthConfig config, GoogleAuthorizationService authorization, GoogleAuthorizationUrls urls,
            GoogleAuthDeliveryContext delivery, CredentialVaultService vault) {
        this.config = config;
        this.authorization = authorization;
        this.urls = urls;
        this.delivery = delivery;
        this.vault = vault;
    }

    @Override
    public boolean claims(String text) {
        return find(text).isPresent();
    }

    @Override
    public String handle(String text) {
        return find(text)
                .map(address -> reply(authorization.completeFrom(address, CHANNEL)))
                .orElse("That message has no Google callback address.");
    }

    private String reply(GoogleAuthorizationService.Outcome outcome) {
        if (!outcome.needsNewLink() || !urls.clientConfigured()) {
            return outcome.message();
        }
        if (vault.hasUsableRefreshToken() && !vault.reauthorizationRequired()) {
            return outcome.status() == GoogleAuthorizationService.Status.INVALID_STATE ? ALREADY_CONNECTED : outcome.message();
        }
        return outcome.message() + "\n\nHere is a new link:\n\n"
                + urls.issue(delivery.memoryId(), delivery.providerId(), delivery.chatId())
                + "\n\n" + GoogleAuthorizationUrls.LINK_LIFETIME
                + " Paste here the address your browser ends on, if the page does not load.";
    }

    private Optional<GoogleCallbackAddress> find(String text) {
        return GoogleCallbackAddress.findIn(text, GoogleCallbackAddress.pathOf(config.redirectUri()));
    }
}
