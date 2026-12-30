package dev.omatheusmesmo.qlawkus.tool.access;

import java.util.List;

import io.quarkus.runtime.annotations.RecordableConstructor;

/**
 * Whether a tool can take data out to someone other than the owner.
 *
 * @param possible whether any call can
 * @param onlyWith the arguments that make a call do it, or empty when every call does
 */
public record Egress(boolean possible, List<String> onlyWith) {

    public static final Egress NEVER = new Egress(false, List.of());
    public static final Egress ALWAYS = new Egress(true, List.of());

    @RecordableConstructor
    public Egress {
        onlyWith = List.copyOf(onlyWith);
    }

    /** What the class says of a tool that declares nothing. */
    public static Egress of(AccessClass accessClass) {
        return accessClass == AccessClass.SEND || accessClass == AccessClass.EXECUTE ? ALWAYS : NEVER;
    }
}
