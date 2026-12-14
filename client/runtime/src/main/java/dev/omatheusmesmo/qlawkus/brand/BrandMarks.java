package dev.omatheusmesmo.qlawkus.brand;

import dev.omatheusmesmo.qlawkus.card.CardState;

/**
 * The status marks every surface renders the same way, so a state reads alike on each platform and a system
 * message is recognisable without colour (Telegram and WhatsApp have none). The marks are plain Unicode, not
 * emoji: emoji render differently on every client and would dilute the meaning. Tool-category emoji in tool
 * progress are a separate vocabulary and stay as they are.
 */
public final class BrandMarks {

    public static final String WORKING = "◐";
    public static final String DONE = "●";
    public static final String NEEDS_YOU = "◆";
    public static final String FAILED = "✕";
    public static final String WAITING = "○";

    private static final String FILLED = "▰";
    private static final String EMPTY = "▱";
    private static final int MAX_SEGMENTS = 10;

    private BrandMarks() {
    }

    /** The mark of a card state, the one every surface shows before the card's title. */
    public static String of(CardState state) {
        return switch (state) {
            case WORKING -> WORKING;
            case DONE -> DONE;
            case NEEDS_YOU -> NEEDS_YOU;
            case FAILED -> FAILED;
            case WAITING -> WAITING;
        };
    }

    /**
     * A segment bar with one segment per step when there are at most ten steps, otherwise ten segments scaled
     * to the share done, followed by the count. Returns an empty string when there are no steps, and clamps
     * {@code done} into {@code [0, total]}. Any step done fills at least one segment, and an unfinished bar
     * never fills completely, so the bar cannot show zero or full for a partial state.
     */
    public static String progress(int done, int total) {
        if (total <= 0) {
            return "";
        }
        int clamped = Math.max(0, Math.min(done, total));
        int segments = Math.min(total, MAX_SEGMENTS);
        int filled = (int) Math.round((double) clamped * segments / total);
        int lowest = clamped > 0 ? 1 : 0;
        int highest = clamped < total ? segments - 1 : segments;
        filled = Math.max(lowest, Math.min(filled, highest));
        return FILLED.repeat(filled) + EMPTY.repeat(segments - filled) + " " + clamped + "/" + total;
    }
}
