package dev.omatheusmesmo.qlawkus.model;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import io.quarkiverse.langchain4j.QuarkusHttpException;

/**
 * Extracts a retry pacing delay from HTTP 429 and 503 provider response headers attached to a
 * model failure chain.
 */
public final class RateLimitHeaders {

    static final String RETRY_AFTER = "Retry-After";
    static final String RESET_REQUESTS = "x-ratelimit-reset-requests";
    static final String RESET_TOKENS = "x-ratelimit-reset-tokens";
    static final String REMAINING_REQUESTS = "x-ratelimit-remaining-requests";
    static final String REMAINING_TOKENS = "x-ratelimit-remaining-tokens";
    static final String RATELIMIT_RESET = "ratelimit-reset";
    static final String X_RATELIMIT_RESET = "x-ratelimit-reset";

    private static final double EPOCH_THRESHOLD_SECONDS = 1_000_000_000.0;
    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d+(?:\\.\\d+)?");
    private static final Pattern DURATION_WHOLE = Pattern.compile("(?:\\d++(?:\\.\\d++)?+(?:ms|us|\\u00b5s|h|m|s))++");
    private static final Pattern DURATION_PART = Pattern.compile("\\G(\\d++(?:\\.\\d++)?+)(ms|us|\\u00b5s|h|m|s)");
    private static final List<DateTimeFormatter> HTTP_DATE_FORMATS = List.of(
            DateTimeFormatter.RFC_1123_DATE_TIME,
            new DateTimeFormatterBuilder().appendPattern("EEEE, dd-MMM-yy HH:mm:ss zzz").toFormatter(Locale.US),
            new DateTimeFormatterBuilder().appendPattern("EEE MMM d HH:mm:ss yyyy").toFormatter(Locale.US)
                    .withZone(ZoneOffset.UTC));

    private RateLimitHeaders() {
    }

    /** A parsed provider backoff suggestion along with the HTTP status and header that supplied it. */
    public record Hint(Duration delay, int status, String header) {
    }

    /** Convenience overload of {@link #retryDelay(Throwable, Clock)} using the UTC system clock. */
    public static Optional<Hint> retryDelay(Throwable failure) {
        return retryDelay(failure, Clock.systemUTC());
    }

    /**
     * Reads {@code Retry-After} (for 429 and 503) or rate-limit reset headers (for 429) from the
     * nearest HTTP exception in {@code failure}'s cause chain.
     */
    public static Optional<Hint> retryDelay(Throwable failure, Clock clock) {
        if (failure == null) {
            return Optional.empty();
        }
        Clock effectiveClock = clock != null ? clock : Clock.systemUTC();
        Optional<QuarkusHttpException> httpFailure = FailureChain.first(failure, QuarkusHttpException.class);
        if (httpFailure.isPresent()) {
            QuarkusHttpException http = httpFailure.get();
            return fromHeaders(http.statusCode(), http::header, effectiveClock);
        }
        Optional<WebApplicationException> webFailure = FailureChain.first(failure, WebApplicationException.class);
        if (webFailure.isPresent()) {
            Response response = webFailure.get().getResponse();
            if (response != null) {
                return fromHeaders(response.getStatus(), name -> Optional.ofNullable(response.getHeaderString(name)),
                        effectiveClock);
            }
        }
        return Optional.empty();
    }

    private static Optional<Hint> fromHeaders(int status, Function<String, Optional<String>> headerLookup, Clock clock) {
        if (status != 429 && status != 503 && status != 529) {
            return Optional.empty();
        }
        Optional<Duration> retryAfter = headerLookup.apply(RETRY_AFTER)
                .flatMap(value -> parseRetryAfter(value, clock));
        if (retryAfter.isPresent()) {
            return Optional.of(new Hint(retryAfter.get(), status, RETRY_AFTER));
        }
        if (status != 429) {
            return Optional.empty();
        }
        Optional<Duration> resetRequests = headerLookup.apply(RESET_REQUESTS)
                .flatMap(value -> parseResetDuration(value, clock));
        Optional<Duration> resetTokens = headerLookup.apply(RESET_TOKENS)
                .flatMap(value -> parseResetDuration(value, clock));
        Optional<Hint> rateLimitBucketHint = selectBucketHint(status, headerLookup, resetRequests, resetTokens);
        if (rateLimitBucketHint.isPresent()) {
            return rateLimitBucketHint;
        }
        Optional<Duration> rateLimitReset = headerLookup.apply(RATELIMIT_RESET)
                .flatMap(value -> parseResetDuration(value, clock));
        if (rateLimitReset.isPresent()) {
            return Optional.of(new Hint(rateLimitReset.get(), status, RATELIMIT_RESET));
        }
        return headerLookup.apply(X_RATELIMIT_RESET)
                .flatMap(value -> parseResetDuration(value, clock))
                .map(delay -> new Hint(delay, status, X_RATELIMIT_RESET));
    }

    private static Optional<Hint> selectBucketHint(
            int status,
            Function<String, Optional<String>> headerLookup,
            Optional<Duration> resetRequests,
            Optional<Duration> resetTokens) {
        if (resetRequests.isPresent() && resetTokens.isPresent()) {
            boolean requestsExhausted = isZero(parseOptionalInt(headerLookup.apply(REMAINING_REQUESTS)));
            boolean tokensExhausted = isZero(parseOptionalInt(headerLookup.apply(REMAINING_TOKENS)));
            if (requestsExhausted && !tokensExhausted) {
                return Optional.of(new Hint(resetRequests.get(), status, RESET_REQUESTS));
            }
            if (tokensExhausted && !requestsExhausted) {
                return Optional.of(new Hint(resetTokens.get(), status, RESET_TOKENS));
            }
            if (resetRequests.get().compareTo(resetTokens.get()) >= 0) {
                return Optional.of(new Hint(resetRequests.get(), status, RESET_REQUESTS));
            }
            return Optional.of(new Hint(resetTokens.get(), status, RESET_TOKENS));
        }
        if (resetRequests.isPresent()) {
            return Optional.of(new Hint(resetRequests.get(), status, RESET_REQUESTS));
        }
        return resetTokens.map(delay -> new Hint(delay, status, RESET_TOKENS));
    }

    private static boolean isZero(OptionalInt value) {
        return value.isPresent() && value.getAsInt() == 0;
    }

    private static OptionalInt parseOptionalInt(Optional<String> headerValue) {
        if (headerValue.isEmpty()) {
            return OptionalInt.empty();
        }
        String trimmed = headerValue.get().trim();
        if (trimmed.isEmpty()) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(trimmed));
        } catch (NumberFormatException ignored) {
            return OptionalInt.empty();
        }
    }

    private static Optional<Duration> parseRetryAfter(String raw, Clock clock) {
        if (raw == null) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        if (NUMBER.matcher(trimmed).matches()) {
            return parseNonNegativeSeconds(trimmed).map(Duration::ofMillis);
        }
        return parseHttpDate(trimmed).map(target -> {
            Duration delta = Duration.between(clock.instant(), target.toInstant());
            return delta.isNegative() ? Duration.ZERO : delta;
        });
    }

    private static Optional<ZonedDateTime> parseHttpDate(String value) {
        String normalized = value.replaceAll("\\s+", " ");
        return HTTP_DATE_FORMATS.stream()
                .map(format -> parseWith(normalized, format))
                .flatMap(Optional::stream)
                .findFirst();
    }

    private static Optional<ZonedDateTime> parseWith(String value, DateTimeFormatter format) {
        try {
            return Optional.of(ZonedDateTime.parse(value, format));
        } catch (DateTimeParseException ignored) {
            return Optional.empty();
        }
    }

    private static Optional<Duration> parseResetDuration(String raw, Clock clock) {
        if (raw == null) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        if (NUMBER.matcher(trimmed).matches()) {
            return parseNumericReset(trimmed, clock);
        }
        if (!DURATION_WHOLE.matcher(trimmed).matches()) {
            return Optional.empty();
        }
        Matcher part = DURATION_PART.matcher(trimmed);
        long totalMillis = 0L;
        while (part.find()) {
            double amount;
            try {
                amount = Double.parseDouble(part.group(1));
            } catch (NumberFormatException ignored) {
                return Optional.empty();
            }
            if (!Double.isFinite(amount) || amount < 0.0) {
                return Optional.empty();
            }
            double unitMillis = switch (part.group(2)) {
                case "h" -> 3_600_000.0;
                case "m" -> 60_000.0;
                case "s" -> 1_000.0;
                case "ms" -> 1.0;
                case "us", "\u00b5s" -> 0.001;
                default -> 0.0;
            };
            long partMillis = clampMillis(amount * unitMillis);
            totalMillis = clampAdd(totalMillis, partMillis);
        }
        return Optional.of(Duration.ofMillis(totalMillis));
    }

    private static Optional<Duration> parseNumericReset(String trimmed, Clock clock) {
        double seconds;
        try {
            seconds = Double.parseDouble(trimmed);
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
        if (!Double.isFinite(seconds) || seconds < 0.0) {
            return Optional.empty();
        }
        if (seconds >= EPOCH_THRESHOLD_SECONDS) {
            long epochMillis = clampMillis(seconds * 1_000.0);
            Duration delta = Duration.between(clock.instant(), Instant.ofEpochMilli(epochMillis));
            return Optional.of(delta.isNegative() ? Duration.ZERO : delta);
        }
        return Optional.of(Duration.ofMillis(clampMillis(seconds * 1_000.0)));
    }

    private static Optional<Long> parseNonNegativeSeconds(String trimmed) {
        double seconds;
        try {
            seconds = Double.parseDouble(trimmed);
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
        if (!Double.isFinite(seconds) || seconds < 0.0) {
            return Optional.empty();
        }
        return Optional.of(clampMillis(seconds * 1_000.0));
    }

    private static long clampMillis(double millis) {
        if (!Double.isFinite(millis) || millis >= Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        if (millis <= 0.0) {
            return 0L;
        }
        return Math.round(millis);
    }

    private static long clampAdd(long a, long b) {
        long sum = a + b;
        if (((a ^ sum) & (b ^ sum)) < 0) {
            return Long.MAX_VALUE;
        }
        return sum;
    }
}
