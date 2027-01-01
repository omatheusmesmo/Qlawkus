package dev.omatheusmesmo.qlawkus.approval;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Runtime configuration for the owner approval gate. Gating a tool is opt-in: with no tool named in
 * {@link #tools()} no tool is gated by name. {@link #holdUnseenAddresses()} looks at single calls and is on.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.approval")
public interface ApprovalConfig {

    /**
     * Names of {@code @QlawTool} tools whose calls wait for the owner's approval before they run.
     * Matching is exact, on the tool's name as the model sees it. Tools declared on the AI service
     * itself are not gated.
     */
    Optional<List<String>> tools();

    /**
     * How long a pending request stays decidable. After this the request expires and the action never
     * runs, however late the owner answers.
     */
    @WithDefault("24h")
    Duration expiry();

    /**
     * Most requests that may wait for the owner at once. A call beyond this is refused rather than
     * queued, so a looping model cannot bury the owner in requests.
     */
    @WithDefault("50")
    int maxPending();

    /**
     * Longest argument text shown in a request's preview. The full arguments are kept in the record for
     * inspection and are what the approved call runs; only the preview sent to the chat is shortened.
     */
    @WithDefault("500")
    int previewMaxChars();

    /**
     * Whether a call that would reach a web address waits for the owner when the conversation shows content from
     * outside (a web page, a search result, an email, a remote MCP tool) and the address is one the model put together
     * itself. Such an address can carry private data out, on the order of a text the model read. An address the owner
     * wrote is never held; one that a page links to may be opened as a page, but not used in a command.
     */
    @WithDefault("true")
    boolean holdUnseenAddresses();

    /**
     * How long a grant made from an approval card lets later calls of that tool in that conversation run without
     * asking. {@code 0} takes the action off every card and refuses a grant.
     */
    @WithDefault("1h")
    Duration grantDuration();

    /**
     * The longest a grant may last. A longer {@code qlawkus.approval.grant-duration} is cut to this.
     */
    @WithDefault("8h")
    Duration grantMax();

    /**
     * How long a grant made now lasts: {@link #grantDuration()} cut to {@link #grantMax()}, or empty when grants
     * are off.
     */
    static Optional<Duration> grantFor(ApprovalConfig config) {
        Duration wanted = config.grantDuration();
        Duration longest = config.grantMax();
        if (wanted.isNegative() || wanted.isZero() || longest.isNegative() || longest.isZero()) {
            return Optional.empty();
        }
        return Optional.of(wanted.compareTo(longest) <= 0 ? wanted : longest);
    }
}
