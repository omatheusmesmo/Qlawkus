package dev.omatheusmesmo.qlawkus.waiting;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.SpendStatus;

/** One entry for the whole agent while the spending limit stops background work. */
@ApplicationScoped
public class SpendWaiting implements WaitingSource {

    private final SpendGate spending;

    @Inject
    public SpendWaiting(SpendGate spending) {
        this.spending = spending;
    }

    @Override
    public List<WaitingItem> waiting() {
        SpendStatus status = spending.status();
        if (!status.backgroundStopped()) {
            return List.of();
        }
        return List.of(new WaitingItem(WaitingKind.SPENDING_LIMIT, "agent", since(status),
                "Background work is stopped by the spending limit", "/console#spending",
                List.of(new WaitingAction("raise", "PUT", "/api/admin/usage/limits")), false));
    }

    /** The start of the period that is over, or of the day when none can be told. */
    static Instant since(SpendStatus status) {
        if (!over(status.day()) && over(status.month())) {
            return status.month().resetsAt().minusMonths(1).toInstant();
        }
        return status.day().resetsAt().minusDays(1).toInstant();
    }

    private static boolean over(SpendStatus.Period period) {
        BigDecimal limit = period.limit();
        return limit != null && period.spent() != null && period.spent().compareTo(limit) >= 0;
    }
}
