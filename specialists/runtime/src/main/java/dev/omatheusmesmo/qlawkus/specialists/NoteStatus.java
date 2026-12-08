package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Locale;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** Delivery status of an owner note sent to a crew worker. */
@RegisterForReflection
public enum NoteStatus {
    QUEUED,
    DELIVERED,
    UNDELIVERED;

    String word() {
        return name().toLowerCase(Locale.ROOT);
    }
}
