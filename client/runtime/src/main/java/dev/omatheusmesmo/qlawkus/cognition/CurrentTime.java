package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;

/**
 * The sentence that tells the model what time it is on the owner's clock. It changes on every request, so it belongs
 * at the end of one and never in the system message.
 */
@ApplicationScoped
public class CurrentTime {

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("EEEE, yyyy-MM-dd HH:mm:ss zzz (XXX)",
            Locale.ENGLISH);

    private final AgentConfig config;

    Clock clock = Clock.systemUTC();

    @Inject
    public CurrentTime(AgentConfig config) {
        this.config = config;
    }

    public String sentence() {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(ZoneId.of(config.timezone())));
        return "Right now it is **" + now.format(FORMAT) + "**.";
    }
}
