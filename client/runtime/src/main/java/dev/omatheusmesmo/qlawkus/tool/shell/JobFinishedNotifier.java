package dev.omatheusmesmo.qlawkus.tool.shell;

/**
 * Tells the chat that started a job that it ended. The registry depends on this rather than on CDI events so the
 * job lifecycle runs without a container, as {@code ApprovalNotifier} does for approvals.
 */
@FunctionalInterface
public interface JobFinishedNotifier {

    /** Sends {@code text}, one line, to the chat {@code chatId} of the provider {@code providerId}. */
    void finished(String providerId, String chatId, String text);
}
