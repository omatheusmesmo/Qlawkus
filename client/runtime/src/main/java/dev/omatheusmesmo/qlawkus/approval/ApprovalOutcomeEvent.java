package dev.omatheusmesmo.qlawkus.approval;

import java.util.List;

/** An independent decision or all accepted denials from one command at one destination. */
public record ApprovalOutcomeEvent(ApprovalRequest request, List<ApprovalRequest> batch) {

    public ApprovalOutcomeEvent {
        batch = List.copyOf(batch);
    }

    public ApprovalOutcomeEvent(ApprovalRequest request) {
        this(request, List.of());
    }
}
