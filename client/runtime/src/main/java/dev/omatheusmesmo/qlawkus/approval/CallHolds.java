package dev.omatheusmesmo.qlawkus.approval;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.guard.ExposureGuard;
import tools.jackson.databind.JsonNode;

/**
 * The guards that can hold a single call. What the turn has read goes first, because its reason is on the card. A held
 * call is queued with the arguments its tool settles.
 */
@ApplicationScoped
public class CallHolds implements ApprovalToolExecutor.CallHold {

    private final ExposureGuard exposure;
    private final DoubtHold doubt;
    private final UnseenAddressGuard addresses;
    private final Instance<SettlesArguments> settlers;

    @Inject
    public CallHolds(ExposureGuard exposure, DoubtHold doubt, UnseenAddressGuard addresses,
            @Any Instance<SettlesArguments> settlers) {
        this.exposure = exposure;
        this.doubt = doubt;
        this.addresses = addresses;
        this.settlers = settlers;
    }

    @Override
    public boolean holds(String toolName, String arguments, Object memoryId) {
        boolean exposed = exposure.holds(toolName, arguments, memoryId);
        boolean doubted = doubt.holds(toolName, arguments, memoryId);
        return exposed || doubted || addresses.holds(toolName, arguments, memoryId);
    }

    @Override
    public void noteAlreadyHeld(String toolName, String arguments, Object memoryId) {
        doubt.holds(toolName, arguments, memoryId);
    }

    @Override
    public String settle(String toolName, String arguments, String memoryId) {
        JsonNode call = ApprovalBinding.parse(arguments);
        for (SettlesArguments settler : settlers) {
            call = settler.settle(toolName, call, memoryId);
        }
        return call.toString();
    }
}
