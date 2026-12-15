package dev.omatheusmesmo.qlawkus.console.management;

import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import dev.omatheusmesmo.qlawkus.dto.ApprovalView;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;

/**
 * The owner's approval queue. A read view over the store: the decisions themselves are driven from the
 * page by HTMX against {@code /api/admin/approvals}, so the console never re-implements a decision.
 */
@Path("/console/approvals")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class ApprovalsConsoleResource {

    private final Template approvals;
    private final ApprovalStore store;
    private final ApprovalService service;

    public ApprovalsConsoleResource(@Location("console/approvals.html") Template approvals, ApprovalStore store,
            ApprovalService service) {
        this.approvals = approvals;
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
        List<ApprovalRow> decided = requests.stream()
                .filter(request -> request.status() != ApprovalStatus.PENDING)
                .map(this::row)
                .toList();
        return approvals
                .data("active", "approvals")
                .data("pending", pending)
                .data("decided", decided)
                .data("pendingCount", pending.size())
                .data("tally", ApprovalTally.of(requests.stream().map(ApprovalRequest::status).toList()));
    }

    private ApprovalRow row(ApprovalRequest request) {
        return ApprovalRow.of(ApprovalView.summary(request), CardView.from(service.cardFor(request)));
    }
}
