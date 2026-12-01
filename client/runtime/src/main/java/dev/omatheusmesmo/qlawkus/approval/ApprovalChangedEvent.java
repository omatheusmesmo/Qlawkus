package dev.omatheusmesmo.qlawkus.approval;

/**
 * A state a request reached after its prompt, for the channel that showed the prompt to edit its card. Every
 * change is reported, including the ones nothing resumes from (an expiry, a refused binding). Observed
 * asynchronously, so two changes of one request can arrive out of order.
 */
public record ApprovalChangedEvent(ApprovalRequest request) {
}
