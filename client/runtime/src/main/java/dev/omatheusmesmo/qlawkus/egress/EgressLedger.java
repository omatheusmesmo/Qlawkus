package dev.omatheusmesmo.qlawkus.egress;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.AgentEgressConfig.Mode;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

/**
 * The hosts the agent sent a request to since it started, and the ones it was kept from. It holds a host and a port and
 * never the rest of an address, which can carry private text or a key, and it is not written to disk.
 *
 * <p>
 * It is called on event loops, so it neither blocks nor looks a name up.
 */
@ApplicationScoped
public class EgressLedger {

    /** The model chooses the pages it reads, so the list has an end. */
    static final int CAPACITY = 512;

    /** A refused host costs the model nothing to name, so this list is shorter and drops the oldest. */
    static final int REFUSED_CAPACITY = 128;

    private final AgentEgressConfig config;

    private final AgentMeters meters;

    private final Clock clock;

    private final Instant since;

    private final Map<Key, Traffic> seen = new ConcurrentHashMap<>();

    private final Map<Key, Traffic> refused = new ConcurrentHashMap<>();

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
    void record(EgressRoute route, URI address) {
        if (config.mode() == Mode.OFF) {
            return;
        }
        meters.egressRequest(route.label(), true);
        EgressTarget.of(address).ifPresent(target -> count(new Key(target, route)));
    }

    /** Notes a request that was not sent. */
    void refuse(EgressRoute route, URI address) {
        meters.egressRequest(route.label(), false);
        EgressTarget.of(address).ifPresent(target -> {
            again(refused, new Key(target, route));
            while (refused.size() > REFUSED_CAPACITY) {
                oldest(refused).ifPresent(refused::remove);
            }
        });
    }

    /** The most recently reached first. */
    public List<Destination> destinations() {
        return latestFirst(seen);
    }

    /** The hosts a request was not sent to, the most recent first. */
    public List<Destination> refused() {
        return latestFirst(refused);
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

    private void count(Key key) {
        if (seen.size() >= CAPACITY && !seen.containsKey(key)) {
            unlisted.increment();
            return;
        }
        again(seen, key);
    }

    private void again(Map<Key, Traffic> list, Key key) {
        Instant now = clock.instant();
        list.merge(key, new Traffic(now, now, 1), (traffic, first) -> traffic.again(now));
    }

    private static Optional<Key> oldest(Map<Key, Traffic> list) {
        return list.entrySet().stream().min(Comparator.comparing(entry -> entry.getValue().last())).map(Map.Entry::getKey);
    }

    private static List<Destination> latestFirst(Map<Key, Traffic> list) {
        return list.entrySet().stream().map(entry -> entry.getValue().at(entry.getKey()))
                .sorted(Comparator.comparing(Destination::last).reversed().thenComparing(Destination::host)).toList();
    }

    /** Where the agent sent requests, through which client, and when. */
    public record Destination(String host, int port, EgressRoute route, Instant first, Instant last, long requests) {
    }

    private record Key(EgressTarget target, EgressRoute route) {
    }

    private record Traffic(Instant first, Instant last, long requests) {

        Traffic again(Instant now) {
            return new Traffic(first, now, requests + 1);
        }

        Destination at(Key key) {
            return new Destination(key.target().host(), key.target().port(), key.route(), first, last, requests);
        }
    }
}
