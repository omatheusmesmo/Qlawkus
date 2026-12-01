package dev.omatheusmesmo.qlawkus.approval;

import java.util.Objects;

/**
 * How a gated call reads to the owner: a title that names the effect ("Approve deleting an event?"), one
 * summary line built from the call's arguments, and the labels of the two decision buttons ("Delete" and
 * "Keep"). The title and the labels are fixed text the tool owns; only the summary carries argument text,
 * so the approval service redacts and bounds that and nothing else.
 */
public record ApprovalEffect(String title, String summary, String approveLabel, String denyLabel) {

    public static final String APPROVE = "Approve";
    public static final String DENY = "Deny";

    public ApprovalEffect {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(summary, "summary");
        Objects.requireNonNull(approveLabel, "approveLabel");
        Objects.requireNonNull(denyLabel, "denyLabel");
    }

    /** An effect whose buttons keep the default Approve and Deny labels. */
    public static ApprovalEffect of(String title, String summary) {
        return new ApprovalEffect(title, summary, APPROVE, DENY);
    }

    ApprovalEffect withSummary(String shown) {
        return new ApprovalEffect(title, shown, approveLabel, denyLabel);
    }
}
