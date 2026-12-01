package dev.omatheusmesmo.qlawkus.metrics;

import java.util.Locale;

/**
 * How one {@code @QlawTool} call ended, as the {@code outcome} of the {@code Tool call} line and of
 * {@code qlawkus.tool.invocations}. The set is closed on purpose: a meter tag that could take any string
 * would make the series unbounded.
 */
public enum ToolOutcome {

    /** The tool ran and returned a result. */
    OK,

    /** The approval gate held the call for the owner; nothing ran. */
    HELD,

    /** The call was refused before it ran: a veto, a confinement check, a refused approval or a waiting contributed tool. */
    REFUSED,

    /** The tool threw, or returned a failure it signals. */
    ERROR;

    public String tag() {
        return name().toLowerCase(Locale.ROOT);
    }
}
