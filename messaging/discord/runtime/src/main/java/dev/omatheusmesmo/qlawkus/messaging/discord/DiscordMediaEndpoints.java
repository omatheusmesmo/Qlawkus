package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.net.URI;
import java.util.List;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;

/** The hosts Discord keeps attachments on. */
@ApplicationScoped
class DiscordMediaEndpoints implements EgressEndpoints {

    static final Set<String> HOSTS = Set.of("cdn.discordapp.com", "media.discordapp.net");

    private final List<URI> endpoints;

    @Inject
    DiscordMediaEndpoints() {
        this.endpoints = EgressEndpoints.addresses(HOSTS.stream().map("https://"::concat));
    }

    @Override
    public List<URI> endpoints() {
        return endpoints;
    }
}
