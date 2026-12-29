package dev.omatheusmesmo.qlawkus.approval;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.guard.ExposureGuard;

/** The guards that can hold a single call. What the turn has read goes first, because its reason is on the card. */
@ApplicationScoped
public class CallHolds implements ApprovalToolExecutor.CallHold {

    private final ExposureGuard exposure;
    private final UnseenAddressGuard addresses;

    @Inject
    public CallHolds(ExposureGuard exposure, UnseenAddressGuard addresses) {
        this.exposure = exposure;
        this.addresses = addresses;
    }

    @Override
    public boolean holds(String toolName, String arguments, Object memoryId) {
        return exposure.holds(toolName, arguments, memoryId) || addresses.holds(toolName, arguments, memoryId);
    }
}
