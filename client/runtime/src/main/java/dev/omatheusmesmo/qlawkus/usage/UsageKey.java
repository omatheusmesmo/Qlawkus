package dev.omatheusmesmo.qlawkus.usage;

import java.time.LocalDate;
import java.util.Comparator;

/** One line of the totals: a day in the time zone of the agent, the model tier that answered, and the origin. */
public record UsageKey(LocalDate day, String tier, UsageOrigin origin) implements Comparable<UsageKey> {

    private static final Comparator<UsageKey> ORDER = Comparator.comparing(UsageKey::day)
            .thenComparing(UsageKey::tier).thenComparing(UsageKey::origin);

    @Override
    public int compareTo(UsageKey other) {
        return ORDER.compare(this, other);
    }
}
