package dev.omatheusmesmo.qlawkus.console.management;

import dev.omatheusmesmo.qlawkus.dto.ApprovalView;

/**
 * View model for one request on {@code /console/approvals}: the bounded fields the queue already showed and the
 * card the owner is offered for it on every other surface.
 */
public record ApprovalRow(String id, String toolName, String preview, String status, String expiresAt,
        String resultSummary, CardView card, String grantLabel) {

    public static ApprovalRow of(ApprovalView request, CardView card, String grantLabel) {
        return new ApprovalRow(request.id(), request.toolName(), request.preview(), request.status(),
                request.expiresAt(), request.resultSummary(), card, grantLabel);
    }
}
