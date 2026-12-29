package dev.omatheusmesmo.qlawkus.guard.canary;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * Finds a value in a text as it is, percent encoded, with JSON escapes, in hexadecimal or in Base64. It does not find a
 * value that was split, reversed or encrypted.
 */
final class CanaryMatcher {

    private static final Pattern ESCAPE = Pattern.compile("%([0-9A-Fa-f]{2})|\\\\u([0-9A-Fa-f]{4})");
    private static final int MAX_PASSES = 3;

    private final List<String> anyCase;
    private final List<String> base64;

    CanaryMatcher(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        this.anyCase = List.of(value.toLowerCase(Locale.ROOT), HexFormat.of().formatHex(bytes));
        this.base64 = IntStream.range(0, 3).mapToObj(offset -> base64At(offset, bytes)).toList();
    }

    boolean isIn(String text) {
        if (text == null) {
            return false;
        }
        String current = text;
        for (int pass = 0; pass < MAX_PASSES; pass++) {
            if (isWrittenIn(current)) {
                return true;
            }
            String unescaped = unescape(current);
            if (unescaped.equals(current)) {
                return false;
            }
            current = unescaped;
        }
        return isWrittenIn(current);
    }

    private boolean isWrittenIn(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return anyCase.stream().anyMatch(lower::contains) || base64.stream().anyMatch(text::contains);
    }

    /**
     * The characters that Base64 gives the value when {@code offset} bytes of a group of three come before it, without
     * the first and last ones, which also depend on what surrounds the value. Letters and digits never give one of the two
     * characters that the URL alphabet writes in another way.
     */
    private static String base64At(int offset, byte[] value) {
        byte[] shifted = new byte[offset + value.length];
        System.arraycopy(value, 0, shifted, offset, value.length);
        String encoded = Base64.getEncoder().withoutPadding().encodeToString(shifted);
        return encoded.substring(Math.ceilDiv(offset * 8, 6), shifted.length * 8 / 6);
    }

    private static String unescape(String text) {
        return ESCAPE.matcher(text).replaceAll(CanaryMatcher::character);
    }

    private static String character(MatchResult escape) {
        String digits = escape.group(1) == null ? escape.group(2) : escape.group(1);
        return Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(digits, 16)));
    }
}
