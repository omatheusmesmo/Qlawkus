package dev.omatheusmesmo.qlawkus.triggers;

/** What kind of webhook a trigger accepts: any body, or signed GitHub events. */
public enum TriggerKind {
    GENERIC,
    GITHUB
}
