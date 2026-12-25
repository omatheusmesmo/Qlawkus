package dev.omatheusmesmo.qlawkus.messaging.discord;

/** Wires crew and task thread helpers for Discord unit tests. */
final class DiscordTestSessions {

    private DiscordTestSessions() {
    }

    static DiscordSessionThreads taskThreads(InMemorySessionStore store) {
        DiscordCrewSessions crew = new DiscordCrewSessions(store);
        return new DiscordSessionThreads(store, crew);
    }

    static DiscordCrewSessions crewSessions(InMemorySessionStore store) {
        return new DiscordCrewSessions(store);
    }

    static DiscordProviderAdapter adapter(
            DiscordConfig config,
            dev.omatheusmesmo.qlawkus.messaging.MediaDownloader downloader,
            dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator orchestrator,
            DiscordSlashCommandRegistrar registrar,
            dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService auth,
            dev.omatheusmesmo.qlawkus.brand.BrandTokens brand,
            DiscordPresence presence,
            DiscordSlashCommands slashCommands,
            DiscordAppEmojis appEmojis,
            InMemorySessionStore store) {
        DiscordCrewSessions crew = crewSessions(store);
        return new DiscordProviderAdapter(config, downloader, orchestrator, registrar, auth, brand, presence,
                slashCommands, appEmojis, crew, taskThreads(store));
    }
}
