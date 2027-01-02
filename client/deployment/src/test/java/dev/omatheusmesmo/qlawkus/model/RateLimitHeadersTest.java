package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;

import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.RateLimitException;
import io.quarkiverse.langchain4j.QuarkusHttpException;

class RateLimitHeadersTest {

    private static final Instant NOW = Instant.parse("2026-12-13T18:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void retryAfterSecondsAndHttpDatesAreParsedOn429() {
        RateLimitHeaders.Hint intSeconds = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("Retry-After", List.of("12"))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(12), intSeconds.delay());
        assertEquals(429, intSeconds.status());
        assertEquals("Retry-After", intSeconds.header());

        RateLimitHeaders.Hint decimalSeconds = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("retry-after", List.of(" 1.5 "))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofMillis(1500), decimalSeconds.delay());

        RateLimitHeaders.Hint zeroSeconds = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("Retry-After", List.of("0"))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ZERO, zeroSeconds.delay());

        String futureDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.ofInstant(NOW.plusSeconds(25), ZoneOffset.UTC));
        RateLimitHeaders.Hint futureHint = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("Retry-After", List.of(futureDate))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(25), futureHint.delay());

        String pastDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.ofInstant(NOW.minusSeconds(10), ZoneOffset.UTC));
        RateLimitHeaders.Hint pastHint = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("Retry-After", List.of(pastDate))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ZERO, pastHint.delay());
    }

    @Test
    void retryAfterAppliesOn503ButRateLimitResetDoesNot() {
        RateLimitHeaders.Hint retryAfter503 = RateLimitHeaders.retryDelay(
                serverError(503, Map.of("Retry-After", List.of("4"))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(4), retryAfter503.delay());
        assertEquals(503, retryAfter503.status());

        assertEquals(Optional.empty(), RateLimitHeaders.retryDelay(
                serverError(503, Map.of("x-ratelimit-reset-requests", List.of("10s"))), FIXED_CLOCK));
    }

    @Test
    void retryAfterAppliesOn529OverloadedButRateLimitResetDoesNot() {
        RateLimitHeaders.Hint retryAfter529 = RateLimitHeaders.retryDelay(
                serverError(529, Map.of("Retry-After", List.of("6"))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(6), retryAfter529.delay());
        assertEquals(529, retryAfter529.status());

        assertEquals(Optional.empty(), RateLimitHeaders.retryDelay(
                serverError(529, Map.of("x-ratelimit-reset-requests", List.of("10s"))), FIXED_CLOCK));
    }

    @Test
    void rateLimitResetBucketSelectionUsesRemainingCountsOrMax() {
        RateLimitHeaders.Hint goDuration = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("x-ratelimit-reset-requests", List.of("6m0s"))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofMinutes(6), goDuration.delay());

        RateLimitHeaders.Hint millisDuration = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("x-ratelimit-reset-requests", List.of("250ms"))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofMillis(250), millisDuration.delay());

        RateLimitHeaders.Hint maxWhenRemainingAbsent = RateLimitHeaders.retryDelay(
                rateLimit(Map.of(
                        "x-ratelimit-reset-requests", List.of("2s"),
                        "x-ratelimit-reset-tokens", List.of("1m30s"))),
                FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(90), maxWhenRemainingAbsent.delay());
        assertEquals("x-ratelimit-reset-tokens", maxWhenRemainingAbsent.header());

        RateLimitHeaders.Hint exhaustedRequestsBucket = RateLimitHeaders.retryDelay(
                rateLimit(Map.of(
                        "x-ratelimit-reset-requests", List.of("2s"),
                        "x-ratelimit-remaining-requests", List.of("0"),
                        "x-ratelimit-reset-tokens", List.of("1m30s"),
                        "x-ratelimit-remaining-tokens", List.of("500"))),
                FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(2), exhaustedRequestsBucket.delay());
        assertEquals("x-ratelimit-reset-requests", exhaustedRequestsBucket.header());

        RateLimitHeaders.Hint exhaustedTokensBucket = RateLimitHeaders.retryDelay(
                rateLimit(Map.of(
                        "x-ratelimit-reset-requests", List.of("2m0s"),
                        "x-ratelimit-remaining-requests", List.of("5"),
                        "x-ratelimit-reset-tokens", List.of("15s"),
                        "x-ratelimit-remaining-tokens", List.of("0"))),
                FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(15), exhaustedTokensBucket.delay());
        assertEquals("x-ratelimit-reset-tokens", exhaustedTokensBucket.header());
    }

    @Test
    void retryAfterAcceptsEveryHttpDateFormat() {
        List<String> httpDates = List.of(
                "Sun, 13 Dec 2026 18:01:30 GMT",
                "Sunday, 13-Dec-26 18:01:30 GMT",
                "Sun Dec 13 18:01:30 2026");
        for (String httpDate : httpDates) {
            RateLimitHeaders.Hint hint = RateLimitHeaders.retryDelay(
                    rateLimit(Map.of("Retry-After", List.of(httpDate))), FIXED_CLOCK).orElseThrow();
            assertEquals(Duration.ofSeconds(90), hint.delay(), httpDate);
        }
    }

    @Test
    void exhaustedBucketWinsWhenTheOtherBucketRemainingHeaderIsMissing() {
        RateLimitHeaders.Hint exhaustedRequestsWithoutTokenRemaining = RateLimitHeaders.retryDelay(
                rateLimit(Map.of(
                        "x-ratelimit-reset-requests", List.of("2s"),
                        "x-ratelimit-remaining-requests", List.of("0"),
                        "x-ratelimit-reset-tokens", List.of("1m30s"))),
                FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(2), exhaustedRequestsWithoutTokenRemaining.delay());
        assertEquals("x-ratelimit-reset-requests", exhaustedRequestsWithoutTokenRemaining.header());

        RateLimitHeaders.Hint exhaustedTokensWithMalformedRequestsRemaining = RateLimitHeaders.retryDelay(
                rateLimit(Map.of(
                        "x-ratelimit-reset-requests", List.of("2m0s"),
                        "x-ratelimit-remaining-requests", List.of("unknown"),
                        "x-ratelimit-reset-tokens", List.of("15s"),
                        "x-ratelimit-remaining-tokens", List.of("0"))),
                FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(15), exhaustedTokensWithMalformedRequestsRemaining.delay());
        assertEquals("x-ratelimit-reset-tokens", exhaustedTokensWithMalformedRequestsRemaining.header());
    }

    @Test
    void standardAndXRateLimitResetSupportDeltaAndEpochSeconds() {
        RateLimitHeaders.Hint delta = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("ratelimit-reset", List.of("18"))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(18), delta.delay());
        assertEquals("ratelimit-reset", delta.header());

        long epochTarget = NOW.plusSeconds(42).getEpochSecond();
        RateLimitHeaders.Hint epoch = RateLimitHeaders.retryDelay(
                rateLimit(Map.of("x-ratelimit-reset", List.of(Long.toString(epochTarget)))), FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(42), epoch.delay());
        assertEquals("x-ratelimit-reset", epoch.header());
    }

    @Test
    void extractsFromWebApplicationExceptionAndIgnoresUnsupportedOrMalformedHeaders() {
        WebApplicationException web429 = new WebApplicationException(
                Response.status(429).header("Retry-After", "7").build());
        RateLimitHeaders.Hint webHint = RateLimitHeaders.retryDelay(web429, FIXED_CLOCK).orElseThrow();
        assertEquals(Duration.ofSeconds(7), webHint.delay());

        assertTrue(RateLimitHeaders.retryDelay(
                serverError(500, Map.of("Retry-After", List.of("10"))), FIXED_CLOCK).isEmpty());
        assertTrue(RateLimitHeaders.retryDelay(
                rateLimit(Map.of("Retry-After", List.of("-5"))), FIXED_CLOCK).isEmpty());
        assertTrue(RateLimitHeaders.retryDelay(
                rateLimit(Map.of("Retry-After", List.of("not-a-date"))), FIXED_CLOCK).isEmpty());
        assertTrue(RateLimitHeaders.retryDelay(
                rateLimit(Map.of("x-ratelimit-reset-requests", List.of("invalid"))), FIXED_CLOCK).isEmpty());
    }

    private static RuntimeException rateLimit(Map<String, List<String>> headers) {
        return new RateLimitException(new QuarkusHttpException(429, "{\"error\":\"rate_limit\"}", headers));
    }

    private static RuntimeException serverError(int status, Map<String, List<String>> headers) {
        return new InternalServerException(new QuarkusHttpException(status, "{\"error\":\"unavailable\"}", headers));
    }
}
