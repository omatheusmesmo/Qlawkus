package dev.omatheusmesmo.qlawkus.tool.review;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How a gated pull request review reads on an approval card. The review body is left out on purpose. */
final class ReviewSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("submitReview", ReviewSummaries::review, ReviewSummaries::reviewInPortuguese)
            .build();

    private ReviewSummaries() {
    }

    private static ApprovalEffect review(JsonNode args) {
        String type = ApprovalText.plain(args, "reviewType", "");
        String pullRequest = ApprovalText.plain(args, "prNumber", "");
        String kind = type.isEmpty() ? "a review" : "a " + type + " review";
        String target = pullRequest.isEmpty() ? "" : " on pull request " + pullRequest;
        return new ApprovalEffect("Approve submitting a pull request review?", "Submit " + kind + target,
                "Submit", "Don't submit");
    }

    private static ApprovalEffect reviewInPortuguese(JsonNode args) {
        String type = ApprovalText.plain(args, "reviewType", "");
        String pullRequest = ApprovalText.plain(args, "prNumber", "");
        String kind = type.isEmpty() ? "uma revisão" : "uma revisão " + type;
        String target = pullRequest.isEmpty() ? "" : " no pull request " + pullRequest;
        return new ApprovalEffect("Aprovar o envio de uma revisão de pull request?", "Enviar " + kind + target,
                "Enviar", "Não enviar");
    }
}
