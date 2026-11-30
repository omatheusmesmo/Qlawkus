package dev.omatheusmesmo.qlawkus.approval;

/**
 * Told when the owner decides an approval raised inside a crew worker, so the crew's board can keep the
 * outcome next to the worker that asked. Implementations must not throw and must bound what they keep.
 */
@FunctionalInterface
public interface CrewOutcomeSink {

    void decided(ApprovalRequest request);
}
