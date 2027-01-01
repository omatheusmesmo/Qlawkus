package dev.omatheusmesmo.qlawkus.usage;

import java.math.BigDecimal;

/** The limits in force. Null means no limit for that period. */
public record SpendLimits(BigDecimal perDay, BigDecimal perMonth) {

    private static final BigDecimal MOST = new BigDecimal(1_000_000_000);
    private static final int MOST_DECIMALS = 4;

    /** Refuses a limit that makes no sense, with a message for the owner. */
    public SpendLimits {
        if (!valid(perDay) || !valid(perMonth)) {
            throw new IllegalArgumentException("A spending limit must be above zero and at most " + MOST + ", with up to "
                    + MOST_DECIMALS + " decimals. Leave it empty for no limit.");
        }
    }

    private static boolean valid(BigDecimal limit) {
        return limit == null || (limit.signum() > 0 && limit.compareTo(MOST) <= 0
                && limit.stripTrailingZeros().scale() <= MOST_DECIMALS);
    }

    BigDecimal of(SpendPeriod period) {
        return period == SpendPeriod.DAY ? perDay : perMonth;
    }

    boolean any() {
        return perDay != null || perMonth != null;
    }
}
