package dev.omatheusmesmo.qlawkus.usage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

/**
 * What the model calls of a day and of its month cost.
 *
 * @param complete whether the stored totals are in it, and not only the calls since the start
 */
record Spent(LocalDate day, BigDecimal ofDay, BigDecimal ofMonth, boolean complete) {

    static Spent sinceTheStart(LocalDate day) {
        return new Spent(day, BigDecimal.ZERO, BigDecimal.ZERO, false);
    }

    /** The sums of {@code month}, which are the totals from the first day of the month to {@code day}. */
    static Spent of(LocalDate day, Map<UsageKey, UsageTotals> month) {
        BigDecimal ofDay = BigDecimal.ZERO;
        BigDecimal ofMonth = BigDecimal.ZERO;
        for (Map.Entry<UsageKey, UsageTotals> line : month.entrySet()) {
            BigDecimal cost = line.getValue().estimatedCost();
            ofMonth = ofMonth.add(cost);
            if (line.getKey().day().equals(day)) {
                ofDay = ofDay.add(cost);
            }
        }
        return new Spent(day, ofDay, ofMonth, true);
    }

    /** The same sums seen on {@code today}: what belongs to an earlier day or month is gone. */
    Spent on(LocalDate today) {
        if (today.equals(day)) {
            return this;
        }
        return YearMonth.from(today).equals(YearMonth.from(day))
                ? new Spent(today, BigDecimal.ZERO, ofMonth, complete)
                : new Spent(today, BigDecimal.ZERO, BigDecimal.ZERO, true);
    }

    Spent plus(LocalDate today, BigDecimal cost) {
        Spent now = on(today);
        return new Spent(today, now.ofDay.add(cost), now.ofMonth.add(cost), now.complete);
    }

    BigDecimal of(SpendPeriod period) {
        return period == SpendPeriod.DAY ? ofDay : ofMonth;
    }
}
