package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;

/**
 * An approval a worker asked for, with its outcome and a link to its row on the Approvals page.
 *
 * @param id      approval request id
 * @param tool    the tool that was gated
 * @param status  the owner's decision, or {@code PENDING}
 * @param summary a redacted, bounded summary of the result
 * @param decided when the owner decided, or null while pending
 * @param href    the approval's place on the Approvals page
 */
public record ApprovalLine(String id, String tool, String status, String summary, TimeLabel decided, String href) {
}
