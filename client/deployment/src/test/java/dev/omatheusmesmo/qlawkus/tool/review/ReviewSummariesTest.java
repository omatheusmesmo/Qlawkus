package dev.omatheusmesmo.qlawkus.tool.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import org.junit.jupiter.api.Test;

class ReviewSummariesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void submittingAReviewNamesTypeAndPullRequestButNeverItsBody() throws Exception {
        ApprovalEffect effect = describe("submitReview",
                "{\"prNumber\":42,\"reviewType\":\"COMMENT\",\"body\":\"looks good SECRET-123\"}");

        assertEquals("Approve submitting a pull request review?", effect.title());
        assertEquals("Submit a COMMENT review on pull request 42", effect.summary());
        assertEquals("Submit", effect.approveLabel());
        assertEquals("Don't submit", effect.denyLabel());
        assertFalse(effect.summary().contains("SECRET"));
    }

    @Test
    void aMissingPullRequestAndTypeReadAsAGenericReview() throws Exception {
        assertEquals("Submit a review", describe("submitReview", "{}").summary());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return ReviewSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
