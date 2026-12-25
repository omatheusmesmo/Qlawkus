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
 */
@ApplicationScoped
public class GooglePasteHandler implements PreModelHandler {

    private static final String CHANNEL = "chat";

    private final GoogleAuthConfig config;
    private final GoogleAuthorizationService authorization;

    @Inject
    public GooglePasteHandler(GoogleAuthConfig config, GoogleAuthorizationService authorization) {
        this.config = config;
        this.authorization = authorization;
    }

    @Override
    public boolean claims(String text) {
        return find(text).isPresent();
    }

    @Override
    public String handle(String text) {
        return find(text)
                .map(address -> authorization.completeFrom(address, CHANNEL).message())
                .orElse("That message has no Google callback address.");
    }

    private Optional<GoogleCallbackAddress> find(String text) {
        return GoogleCallbackAddress.findIn(text, GoogleCallbackAddress.pathOf(config.redirectUri()));
    }
}
