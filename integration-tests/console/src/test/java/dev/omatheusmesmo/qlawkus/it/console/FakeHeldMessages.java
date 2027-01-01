package dev.omatheusmesmo.qlawkus.it.console;

import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.agent.HeldMessages;
import dev.omatheusmesmo.qlawkus.agent.HeldMessagesStatus;

/** Stands in for messaging, which this application does not have. */
@ApplicationScoped
class FakeHeldMessages implements HeldMessages {

    private volatile HeldMessagesStatus status = HeldMessagesStatus.NONE;

    void hold(HeldMessagesStatus waiting) {
        status = waiting;
    }

    @Override
    public HeldMessagesStatus status() {
        return status;
    }

    @Override
    public int discard() {
        int held = status.held();
        status = new HeldMessagesStatus(0, Map.of(), Map.of(), null);
        return held;
    }
}
