package dev.omatheusmesmo.qlawkus.waiting;

import java.util.ArrayList;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.OwnerAction;
import dev.omatheusmesmo.qlawkus.card.MessageCard;

/** Pending approvals, owner actions, and requests a restart left for review. */
@ApplicationScoped
public class ApprovalWaiting implements WaitingSource {

    private final ApprovalService approvals;

    @Inject
    public ApprovalWaiting(ApprovalService approvals) {
        this.approvals = approvals;
    }

    @Override
    public List<WaitingItem> waiting() {
        List<WaitingItem> items = new ArrayList<>();
        for (ApprovalRequest request : approvals.list()) {
            if (request.status() == ApprovalStatus.PENDING) {
                items.add(pending(request));
            } else if (request.status() == ApprovalStatus.NEEDS_REVIEW) {
                items.add(review(request));
            }
        }
        return items;
    }

    private WaitingItem pending(ApprovalRequest request) {
        WaitingKind kind = request.isOwnerAction() ? WaitingKind.OWNER_ACTION : WaitingKind.APPROVAL;
        return new WaitingItem(kind, request.id(), request.createdAt(), summary(request),
                "/console/approvals#approval-" + request.id(),
                List.of(new WaitingAction("approve", "POST", "/api/admin/approvals/" + request.id() + "/approve"),
                        new WaitingAction("deny", "POST", "/api/admin/approvals/" + request.id() + "/deny")),
                false);
    }

    private WaitingItem review(ApprovalRequest request) {
        return new WaitingItem(WaitingKind.INTERRUPTED, request.id(), request.createdAt(), summary(request),
                "/console/approvals#approval-" + request.id(), List.of(), true);
    }

    /**
     * The first line of the card the owner was sent, or the card title when that line says nothing. An owner
     * action with no description of its own falls back to the request preview, which is raw arguments, so it
     * reads as "Confirm &lt;action&gt;" instead.
     */
    private String summary(ApprovalRequest request) {
        MessageCard card = approvals.cardFor(request);
        String line = card.lines().getFirst().value();
        if (request.isOwnerAction() && line.equals(request.preview())) {
            return "Confirm " + request.toolName().substring(OwnerAction.PREFIX.length());
        }
        return line.isBlank() ? card.title() : line;
    }
}
