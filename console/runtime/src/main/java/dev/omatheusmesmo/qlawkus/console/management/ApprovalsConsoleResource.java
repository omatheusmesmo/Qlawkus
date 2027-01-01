package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import dev.omatheusmesmo.qlawkus.dto.ApprovalView;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * The owner's approval queue. A read view over the store: the decisions themselves are driven from the
 * page by HTMX against {@code /api/admin/approvals}, so the console never re-implements a decision.
 */
@Path("/console/approvals")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class ApprovalsConsoleResource {

    private final Template approvals;
    private final Template chatApprovals;
    private final ApprovalStore store;
    private final ApprovalService service;

    public ApprovalsConsoleResource(@Location("console/approvals.html") Template approvals,
            @Location("console/approvals-chat.html") Template chatApprovals, ApprovalStore store,
            ApprovalService service) {
        this.approvals = approvals;
        this.chatApprovals = chatApprovals;
        this.store = store;
        this.service = service;
    }

    @GET
    public TemplateInstance page() {
        List<ApprovalRequest> requests = store.list();
        List<ApprovalRow> pending = requests.stream()
                .filter(request -> request.status() == ApprovalStatus.PENDING)
                .map(this::row)
                .toList();
        List<ApprovalRow> review = requests.stream()
                .filter(request -> request.status() == ApprovalStatus.NEEDS_REVIEW)
                .map(this::row)
                .toList();
        List<ApprovalRow> decided = requests.stream()
                .filter(request -> request.status() != ApprovalStatus.PENDING
                        && request.status() != ApprovalStatus.NEEDS_REVIEW)
                .map(this::row)
                .toList();
        return approvals
                .data("active", "approvals")
                .data("pending", pending)
                .data("review", review)
                .data("decided", decided)
                .data("pendingCount", pending.size())
                .data("tally", ApprovalTally.of(requests.stream().map(ApprovalRequest::status).toList()));
    }

    /**
     * The requests still waiting on the owner that were raised in one conversation, drawn for the chat page that
     * polls it. A request is bound to a session by its working memory id, which is the session id.
     */
    @GET
    @Path("chat")
    public TemplateInstance chat(@QueryParam("sessionId") String sessionId) {
        List<ApprovalRow> pending = sessionId == null || sessionId.isBlank()
                ? List.of()
                : store.list().stream()
                        .filter(request -> request.status() == ApprovalStatus.PENDING
                                || request.status() == ApprovalStatus.NEEDS_REVIEW)
                        .filter(request -> sessionId.strip().equals(request.memoryId()))
                        .map(this::row)
                        .toList();
        return chatApprovals.data("pending", pending);
    }

    private ApprovalRow row(ApprovalRequest request) {
        return ApprovalRow.of(ApprovalView.summary(request), CardView.from(service.cardFor(request)));
    }
}
