package dev.omatheusmesmo.qlawkus.messaging.outbox;

/** What a message waited for when it arrived. */
enum HoldReason {
    QUIET_HOURS("quiet-hours"),
    LIMIT("limit");

    private final String label;

    HoldReason(String label) {
        this.label = label;
    }

    String label() {
        return label;
    }
}
