package dev.omatheusmesmo.qlawkus.tool.access;

import java.util.Objects;

/**
 * Dynamic access classification for a tool that has no build-time {@code @QlawTool} entry, pairing
 * its {@link AccessClass} with a short human-readable source description.
 */
public record DynamicToolAccess(AccessClass accessClass, String source) {

    public DynamicToolAccess {
        Objects.requireNonNull(accessClass, "accessClass");
        Objects.requireNonNull(source, "source");
    }
}
