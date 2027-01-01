package dev.omatheusmesmo.qlawkus.usage;

import java.math.BigDecimal;
import java.time.ZonedDateTime;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Where the spending stands.
 *
 * @param possible whether a limit can work: it needs cost estimation on and a price
 * @param action {@code block} or {@code warn-only}
 * @param source {@code console} when the owner set the limits while the agent runs, or {@code configuration}
 * @param backgroundStopped whether background work waits now
 * @param chatStopped whether the chats of the owner are refused too
 * @param complete whether the stored totals could be read. When not, the sums only hold the calls since the start
 */
@RegisterForReflection
public record SpendStatus(boolean possible, String currency, String action, String source, boolean backgroundStopped,
        boolean chatStopped, boolean complete, Period day, Period month) {

    /**
     * @param limit null when there is none
     * @param percent how much of the limit is spent, or null without a limit
     */
    @RegisterForReflection
    public record Period(BigDecimal spent, BigDecimal limit, Integer percent, ZonedDateTime resetsAt) {
    }
}
