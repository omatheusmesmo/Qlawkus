package dev.omatheusmesmo.qlawkus.egress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.net.ConnectException;
import java.net.URI;
import java.util.Optional;

import jakarta.ws.rs.ProcessingException;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.http.HttpRetryClassifier;
import dev.omatheusmesmo.qlawkus.http.TransientHttpException;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;

/** What becomes of a refusal, which reaches its caller inside the exception of the REST client. */
class EgressRefusalTest {

    private final EgressRefusedException refusal = new EgressRefusedException(
            EgressTarget.of(URI.create("https://model.example/v1")));

    private final ProcessingException fromTheClient = new ProcessingException(refusal);

    @Test
    void itIsNotWorthAnotherAttempt() {
        assertSame(refusal, HttpRetryClassifier.unanswered("unreachable", fromTheClient));
        assertInstanceOf(TransientHttpException.class,
                HttpRetryClassifier.unanswered("unreachable", new ProcessingException(new ConnectException())));
    }

    @Test
    void theOwnerReadsWhyTheModelDidNotAnswer() {
        assertEquals(refusal.getMessage(), ModelProblems.explain(fromTheClient));
        assertEquals(Optional.of(refusal.getMessage()), ModelProblems.ownerReply("conversation", fromTheClient));
    }
}
