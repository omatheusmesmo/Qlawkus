package dev.omatheusmesmo.qlawkus.usage;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;

/** What a spending limit is counted over, in the time zone of the agent. */
public enum SpendPeriod {
    DAY,
    MONTH;

    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The name of the period that {@code day} is in, such as {@code 2027-01-31} or {@code 2027-01}. */
    String idOf(LocalDate day) {
        return this == DAY ? day.toString() : YearMonth.from(day).toString();
    }

    /** The first day of the next period, when the count starts again. */
    LocalDate resetsOn(LocalDate day) {
        return this == DAY ? day.plusDays(1) : day.withDayOfMonth(1).plusMonths(1);
    }
}
