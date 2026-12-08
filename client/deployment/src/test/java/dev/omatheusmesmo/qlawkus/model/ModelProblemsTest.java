package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.langchain4j.exception.HttpException;

class ModelProblemsTest {

    @Test
    void aProviderThatSaysTheContextIsTooLongGetsTheContextActionAndItsWordsStayOut() {
        HttpException failure = new HttpException(400,
                "{\"error\":{\"message\":\"This model's maximum context length is 8192 tokens, private page text\"}}");

        String line = ModelProblems.explain(failure);

        assertTrue(line.endsWith(ModelProblems.CONTEXT_ACTION), line);
        assertFalse(line.contains("private page text"), line);
        assertTrue(ModelProblems.isContextOverflow(failure));
    }

    @Test
    void anotherBadRequestIsNotAContextProblem() {
        HttpException failure = new HttpException(400, "{\"error\":{\"message\":\"invalid tool schema\"}}");

        assertFalse(ModelProblems.isContextOverflow(failure));
        assertFalse(ModelProblems.explain(failure).contains(ModelProblems.CONTEXT_ACTION));
    }

    @Test
    void theSummaryOfAWrappedFailureNamesTheRootCauseTypeButNotItsMessage() {
        RuntimeException failure = new RuntimeException("outer", new IllegalStateException("private detail"));

        assertEquals("RuntimeException, caused by IllegalStateException", ModelProblems.summarize(failure));
        assertEquals("IllegalStateException", ModelProblems.summarize(new IllegalStateException("private")));
    }

    @Test
    void theSummaryOfAnOverflowIsItsOwnMessageWithTheNumbers() {
        ContextOverflowException overflow = new ContextOverflowException(ServedTier.FALLBACK, 9000, 4096);

        String summary = ModelProblems.summarize(new RuntimeException("agent failed", overflow));

        assertEquals(overflow.getMessage(), summary);
        assertTrue(ModelProblems.isContextOverflow(new RuntimeException(overflow)));
    }
}
