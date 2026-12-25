package dev.omatheusmesmo.qlawkus.approval;

import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Implemented by a {@code @QlawTool} bean to say how its gated calls read to the owner. The approval card
 * asks every bean of this type for the tool being held and uses the first effect that comes back; a tool
 * nobody describes, or one whose summary throws, reads "Run &lt;tool&gt;" and never shows its raw arguments
 * as the headline.
 *
 * <p>
 * A summary only reads the arguments it is given. It must never run the call, and it never has to
 * redact or bound its text: the approval service does both before anything reaches a chat. It should still
 * keep each argument short with {@link ApprovalText#clip}, so a long value cannot push the rest of the
 * sentence out of the bound.
 */
@FunctionalInterface
public interface ApprovalSummary {

    /**
     * The effect of calling {@code toolName} with {@code arguments} (the canonical JSON object the request
     * recorded), or empty when this bean does not describe that tool.
     */
    Optional<ApprovalEffect> describe(String toolName, JsonNode arguments);

    /**
     * The same effect worded in {@code language}, the reply language of the conversation (a code such as
     * {@code pt}, or null when none is settled). A bean that only writes English keeps this default.
     */
    default Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return describe(toolName, arguments);
    }
}
