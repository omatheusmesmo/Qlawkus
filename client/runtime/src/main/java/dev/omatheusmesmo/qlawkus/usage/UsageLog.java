package dev.omatheusmesmo.qlawkus.usage;

import java.time.LocalDate;
import java.util.Map;
import java.util.SortedMap;

/** Where the usage totals are kept. */
public interface UsageLog {

    /** Adds the increments of one day to what is stored, all of them or none. */
    void add(Map<UsageKey, UsageTotals> increments);

    /** The totals of the days from {@code from} to {@code to}, both included. */
    SortedMap<UsageKey, UsageTotals> between(LocalDate from, LocalDate to);
}
