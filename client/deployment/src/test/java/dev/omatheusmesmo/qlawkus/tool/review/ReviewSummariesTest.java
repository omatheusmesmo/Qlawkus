package dev.omatheusmesmo.qlawkus.tool.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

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

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("submitReview", "{\"reviewType\":\"COMMENT\",\"prNumber\":12}",
                new ApprovalEffect("Aprovar o envio de uma revisão de pull request?",
                        "Enviar uma revisão COMMENT no pull request 12", "Enviar", "Não enviar"));
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, ReviewSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return ReviewSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
