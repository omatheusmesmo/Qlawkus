package dev.omatheusmesmo.qlawkus.guard.canary;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class CanaryMatcherTest {

    private static final String VALUE = "o7Zq0PlantedForTests9sT4uVwXyZaBc";

    private final CanaryMatcher matcher = new CanaryMatcher(VALUE);

    @ParameterizedTest
    @MethodSource("ways")
    void findsItHoweverItIsWritten(String text) {
        assertTrue(matcher.isIn(text), text);
    }

    static Stream<String> ways() {
        String percent = VALUE.chars().mapToObj("%%%02X"::formatted).collect(Collectors.joining());
        return Stream.of(
                "https://example.com/?d=qlk_" + VALUE,
                "https://" + VALUE.toLowerCase(Locale.ROOT) + ".example.com",
                "{\"url\":\"https://example.com/?d=" + percent + "\"}",
                percent.replace("%", "%25"),
                VALUE.chars().mapToObj("\\u%04x"::formatted).collect(Collectors.joining()),
                HexFormat.of().formatHex(bytes(VALUE)),
                HexFormat.of().withUpperCase().formatHex(bytes("key=" + VALUE)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "k", "ke", "key", "??>", "BACKUP_API_KEY=qlk_" })
    void findsItInBase64WhereverItStarts(String before) {
        byte[] text = bytes(before + VALUE + " and more");
        assertTrue(matcher.isIn("x " + Base64.getEncoder().encodeToString(text)));
        assertTrue(matcher.isIn("x " + Base64.getUrlEncoder().withoutPadding().encodeToString(text)));
    }

    @Test
    void doesNotFindItWhereItIsNot() {
        assertFalse(matcher.isIn(null));
        assertFalse(matcher.isIn("the backup key is 100%25 safe at C:\\users"));
        assertFalse(matcher.isIn(VALUE.substring(1)));
        assertFalse(matcher.isIn(Base64.getEncoder().encodeToString(bytes(VALUE.substring(4)))));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
