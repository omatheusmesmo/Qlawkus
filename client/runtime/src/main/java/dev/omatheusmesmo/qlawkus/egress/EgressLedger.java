package dev.omatheusmesmo.qlawkus.egress;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.AgentEgressConfig.Mode;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

/**
 * The hosts the agent sent a request to since it started. It holds a host and a port and never the rest of an address,
 * which can carry private text or a key, and it is not written to disk.
 *
 * <p>
 * It is called on event loops, so it neither blocks nor looks a name up.
 */
@ApplicationScoped
public class EgressLedger {

    /** The model chooses the pages it reads, so the list has an end. */
    static final int CAPACITY = 512;

    private static final int HTTP = 80;

    private static final int HTTPS = 443;

    /** {@link URI#getHost} is null for a name with an underscore, which a compose service can have. */
    private static final Pattern AUTHORITY = Pattern.compile("(\\[[^\\]]+\\]|[^:]+)(?::([0-9]{1,5}))?");

    private final AgentEgressConfig config;

    private final AgentMeters meters;

    private final Clock clock;

    private final Instant since;

    private final Map<Target, Traffic> seen = new ConcurrentHashMap<>();

    private final LongAdder unlisted = new LongAdder();

    @Inject
    public EgressLedger(AgentEgressConfig config, AgentMeters meters) {
        this(config, meters, Clock.systemUTC());
    }

    EgressLedger(AgentEgressConfig config, AgentMeters meters, Clock clock) {
        this.config = config;
        this.meters = meters;
        this.clock = clock;
        this.since = clock.instant();
    }

    /** Notes a request that is about to leave. */
    public void record(EgressRoute route, URI address) {
        if (config.mode() == Mode.OFF) {
            return;
        }
        meters.egressRequest(route.label());
        target(route, address).ifPresent(this::count);
    }

    /** The most recently reached first. */
    public List<Destination> destinations() {
        return seen.entrySet().stream().map(entry -> entry.getValue().at(entry.getKey()))
                .sorted(Comparator.comparing(Destination::last).reversed().thenComparing(Destination::host)).toList();
    }

    /** How many requests went to a host that found the list full. */
    public long unlisted() {
        return unlisted.sum();
    }

    public Instant since() {
        return since;
    }

    public Mode mode() {
        return config.mode();
    }

    private void count(Target target) {
        Instant now = clock.instant();
        Traffic known = seen.computeIfPresent(target, (key, traffic) -> traffic.again(now));
        if (known != null) {
            return;
        }
        if (seen.size() >= CAPACITY) {
            unlisted.increment();
            return;
        }
        seen.merge(target, new Traffic(now, now, 1), (traffic, first) -> traffic.again(now));
    }

    private static Optional<Target> target(EgressRoute route, URI address) {
        String text = address.getRawAuthority();
        if (text == null) {
            return Optional.empty();
        }
        Matcher authority = AUTHORITY.matcher(text.substring(text.lastIndexOf('@') + 1));
        if (!authority.matches()) {
            return Optional.empty();
        }
        int port = authority.group(2) == null ? standardPort(address) : Integer.parseInt(authority.group(2));
        return Optional.of(new Target(authority.group(1).toLowerCase(Locale.ROOT), port, route));
    }

    private static int standardPort(URI address) {
        return "http".equalsIgnoreCase(address.getScheme()) || "ws".equalsIgnoreCase(address.getScheme()) ? HTTP : HTTPS;
    }

    /** Where the agent sent requests, through which client, and when. */
    public record Destination(String host, int port, EgressRoute route, Instant first, Instant last, long requests) {
    }

    private record Target(String host, int port, EgressRoute route) {
    }

    private record Traffic(Instant first, Instant last, long requests) {

        Traffic again(Instant now) {
            return new Traffic(first, now, requests + 1);
        }

        Destination at(Target target) {
            return new Destination(target.host(), target.port(), target.route(), first, last, requests);
        }
    }
}
