package dev.omatheusmesmo.qlawkus.messaging.outbox;

import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;

import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveOutbox.Rules;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

/** An outbox with no quiet hours and no limit, for tests of what is sent and not of when. */
public final class Outboxes {

    private Outboxes() {
    }

    public static ProactiveOutbox open(ProactiveDelivery delivery) {
        return new ProactiveOutbox(delivery, new HeldMessageFiles(Path.of("target", "no-held-messages")),
                new Rules(Optional.empty(), 0, Duration.ofHours(1), 50, ZoneOffset.UTC), Clock.systemUTC(),
                mock(ScheduledExecutorService.class), AgentMeters.disabled());
    }
}
