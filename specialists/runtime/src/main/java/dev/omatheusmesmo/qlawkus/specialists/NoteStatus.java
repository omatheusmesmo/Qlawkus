package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.util.Locale;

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
