package dev.omatheusmesmo.qlawkus.tools.websearch;

import static org.junit.jupiter.api.Assertions.*;

import java.net.ConnectException;

import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.junit.jupiter.api.Test;

import dev.langchain4j.exception.HttpException;

class WebSearchProblemsTest {

    @Test
    void eachBackendAnswerIsClassifiedByItsStatusOrCause() {
        assertEquals(WebSearchProblems.Failure.RATE_LIMITED, WebSearchProblems.classify(new HttpException(429, "x")));
        assertEquals(WebSearchProblems.Failure.REJECTED, WebSearchProblems.classify(new HttpException(401, "x")));
        assertEquals(WebSearchProblems.Failure.REJECTED, WebSearchProblems.classify(new HttpException(403, "x")));
        assertEquals(WebSearchProblems.Failure.FAILED, WebSearchProblems.classify(new HttpException(503, "x")));
        assertEquals(WebSearchProblems.Failure.FAILED, WebSearchProblems.classify(new HttpException(302, "x")));
        assertEquals(WebSearchProblems.Failure.UNREACHABLE,
                WebSearchProblems.classify(new RuntimeException(new ConnectException("refused"))));
        assertEquals(WebSearchProblems.Failure.PAUSED,
                WebSearchProblems.classify(new CircuitBreakerOpenException("open")));
        assertEquals(WebSearchProblems.Failure.NOT_CONFIGURED,
                WebSearchProblems.classify(new WebSearchUnconfiguredException()));
        assertEquals(WebSearchProblems.Failure.FAILED, WebSearchProblems.classify(new IllegalStateException("x")));
    }

    @Test
    void theWarnLineNamesTheCauseAndTheActionWithoutTheMessage() {
        String line = WebSearchProblems.explain(WebSearchProblems.Failure.RATE_LIMITED,
                new HttpException(429, "private backend text"));

        assertEquals("Web search failed: HttpException, HTTP 429. The search backend is rate limiting searches: "
                + "search less often, or relax its limiter in settings.yml.", line);
    }

    @Test
    void everyNoticeTellsTheModelTheSearchFailedAndNeverReturnsResults() {
        for (WebSearchProblems.Failure kind : WebSearchProblems.Failure.values()) {
            String notice = WebSearchProblems.notice(kind);
            assertTrue(notice.startsWith("Web search is unavailable: "), notice);
            assertTrue(notice.contains("Do not retry"), notice);
        }
    }

    @Test
    void theNotConfiguredNoticeNamesTheSettingToSet() {
        assertTrue(WebSearchProblems.notice(WebSearchProblems.Failure.NOT_CONFIGURED)
                .contains("qlawkus.web-search.base-url"));
    }
}
