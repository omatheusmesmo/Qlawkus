package dev.omatheusmesmo.qlawkus.tool.access;

import java.util.Objects;

import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;

/**
 * Dynamic access classification for a tool that has no build-time {@code @QlawTool} entry, pairing
 * its {@link AccessClass} with a short human-readable source description.
 * A non-null suggested level applies only when the matrix has no explicit or extension policy.
 */
public record DynamicToolAccess(AccessClass accessClass, String source, PermissionLevel suggestedLevel) {
    public DynamicToolAccess(AccessClass accessClass, String source) {
        this(accessClass, source, null);
    }

    public DynamicToolAccess {
        Objects.requireNonNull(accessClass, "accessClass");
        Objects.requireNonNull(source, "source");
    }
}
