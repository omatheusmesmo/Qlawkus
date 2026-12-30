package dev.omatheusmesmo.qlawkus.tool.access;

import io.quarkus.runtime.annotations.RecordableConstructor;

/**
 * The class of one tool and how the build reached it.
 *
 * @param tool the name the model sees
 * @param accessClass what the tool does
 * @param source whether the class was declared, inferred or fell back to the most restrictive
 * @param origin the bean and method that declare the tool, for the build report
 * @param egress whether a call can take data out to someone other than the owner
 * @param outlivesTheTurn whether it writes a text that a later turn follows
 * @param gated whether the permission matrix decides about it, which it does not for a tool an AI service declares
 */
public record ToolAccessEntry(String tool, AccessClass accessClass, AccessSource source, String origin,
        Egress egress, boolean outlivesTheTurn, boolean gated) {

    /** The constructor the build records. */
    @RecordableConstructor
    public ToolAccessEntry {
    }

    /** A tool the permission matrix decides about. */
    public ToolAccessEntry(String tool, AccessClass accessClass, AccessSource source, String origin, Egress egress,
            boolean outlivesTheTurn) {
        this(tool, accessClass, source, origin, egress, outlivesTheTurn, true);
    }

    /** A tool that writes nothing a later turn follows. */
    public ToolAccessEntry(String tool, AccessClass accessClass, AccessSource source, String origin, Egress egress) {
        this(tool, accessClass, source, origin, egress, false);
    }

    /** A tool that declares nothing about taking data out. */
    public ToolAccessEntry(String tool, AccessClass accessClass, AccessSource source, String origin) {
        this(tool, accessClass, source, origin, Egress.of(accessClass));
    }
}
