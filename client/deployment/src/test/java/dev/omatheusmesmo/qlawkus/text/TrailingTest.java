package dev.omatheusmesmo.qlawkus.text;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TrailingTest {

    @ParameterizedTest
    @CsvSource({ "https://a.example/api//, https://a.example/api", "https://a.example, https://a.example", "///, ''",
            "'', ''" })
    void onlyTheRepeatedLastCharacterIsDropped(String url, String expected) {
        assertEquals(expected, Trailing.without(url, '/'));
    }
}
