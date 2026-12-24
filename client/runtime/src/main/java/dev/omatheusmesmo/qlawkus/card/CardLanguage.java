package dev.omatheusmesmo.qlawkus.card;

import java.util.Locale;

/** The languages code can write a card in: Portuguese, and English for any other language or none. */
public final class CardLanguage {

    private CardLanguage() {
    }

    /** Whether {@code language} (a code such as {@code pt} or {@code pt-BR}, or null) is Portuguese. */
    public static boolean isPortuguese(String language) {
        if (language == null) {
            return false;
        }
        String code = language.strip().toLowerCase(Locale.ROOT);
        return code.equals("pt") || code.startsWith("pt-") || code.startsWith("pt_");
    }
}
