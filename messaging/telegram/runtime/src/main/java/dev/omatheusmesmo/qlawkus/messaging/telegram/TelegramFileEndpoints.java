package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.net.URI;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;

/** Where Telegram keeps the files of a chat. Its REST client has an address of its own. */
@ApplicationScoped
class TelegramFileEndpoints implements EgressEndpoints {

    private final List<URI> endpoints;

    @Inject
    TelegramFileEndpoints(TelegramConfig config) {
        this.endpoints = EgressEndpoints.addresses(config.botToken().map(token -> config.apiBaseUrl()).stream());
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }
}
