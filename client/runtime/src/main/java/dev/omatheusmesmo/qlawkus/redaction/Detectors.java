package dev.omatheusmesmo.qlawkus.redaction;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The built-in detectors and a factory for caller-defined ones.
 */
public final class Detectors {

    private static final int MIN_CARD_DIGITS = 13;

    private static final int MAX_CARD_DIGITS = 19;

    private static final int MIN_PHONE_DIGITS = 8;

    private static final int MAX_PHONE_DIGITS = 15;

    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]*");

    private static final Pattern DIGIT_GROUP = Pattern.compile("(?<!\\w)\\d++(?!\\w)");

    private static final Pattern EMAIL_ADDRESS = Pattern.compile(
            "(?<![\\w.+%-])[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+){1,126}(?![\\w-])");

    private static final Pattern INTERNATIONAL_PHONE = Pattern
            .compile("(?<![\\w+])\\+[1-9](?:(?:[ .-]|[ .-]?\\(|\\)[ .-]?)?\\d){7,14}(?!\\w)");

    /**
     * 13 to 19 digits, optionally grouped by a dash or by one or two spaces, accepted only when they start like a payment
     * card and the Luhn check passes. One number in ten passes Luhn by chance, so without the first digits a timestamp in
     * milliseconds or a chat id would be hidden from the model, and the tool it calls next would get a placeholder.
     */
    public static final Detector CARD = new Detector() {
        @Override
        public String name() {
            return "CARD";
        }

        @Override
        public List<Span> find(CharSequence text) {
            List<Span> spans = new ArrayList<>();
            List<Integer> digitAt = new ArrayList<>();
            Matcher group = DIGIT_GROUP.matcher(text);
            while (group.find()) {
                if (!digitAt.isEmpty() && !continuesRun(text, digitAt.getLast(), group.start())) {
                    collectCards(text, digitAt, spans);
                    digitAt.clear();
                }
                for (int i = group.start(); i < group.end(); i++) {
                    digitAt.add(i);
                }
            }
            collectCards(text, digitAt, spans);
            return spans;
        }
    };

    /** The credential shapes in {@link CredentialPatterns}. */
    public static final Detector TOKEN = new PatternDetector("TOKEN", mergedTokenPattern());

    public static final Detector EMAIL = new PatternDetector("EMAIL", EMAIL_ADDRESS);

    /** Numbers written with a leading {@code +} and a country code, 8 to 15 digits in total. */
    public static final Detector PHONE = new Detector() {
        @Override
        public String name() {
            return "PHONE";
        }

        @Override
        public List<Span> find(CharSequence text) {
            List<Span> spans = new ArrayList<>();
            Matcher matcher = INTERNATIONAL_PHONE.matcher(text);
            while (matcher.find()) {
                long digits = text.subSequence(matcher.start(), matcher.end()).chars().filter(Character::isDigit).count();
                if (digits >= MIN_PHONE_DIGITS && digits <= MAX_PHONE_DIGITS) {
                    spans.add(new Span(matcher.start(), matcher.end()));
                }
            }
            return spans;
        }
    };

    private Detectors() {
    }

    /**
     * A detector for a pattern the caller defines. The name must be a letter followed by letters, digits or
     * underscores, because it ends up inside the placeholder.
     */
    public static Detector custom(String name, String regex) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("A detector name is a letter followed by letters, digits or underscores");
        }
        if (regex == null || regex.isEmpty()) {
            throw new IllegalArgumentException("A custom detector needs a pattern");
        }
        return new PatternDetector(name, Pattern.compile(regex));
    }

    private static Pattern mergedTokenPattern() {
        return Pattern.compile(String.join("|",
                CredentialPatterns.GITHUB_TOKEN.pattern(),
                CredentialPatterns.PROVIDER_KEY.pattern(),
                CredentialPatterns.DISCORD_TOKEN.pattern(),
                CredentialPatterns.TELEGRAM_URL_TOKEN.pattern(),
                CredentialPatterns.TELEGRAM_TOKEN.pattern(),
                CredentialPatterns.BEARER.pattern()));
    }

    /** Groups belong to one number when a dash or up to two spaces separate them. */
    private static boolean continuesRun(CharSequence text, int lastDigit, int nextStart) {
        String separator = text.subSequence(lastDigit + 1, nextStart).toString();
        return separator.equals(" ") || separator.equals("  ") || separator.equals("-");
    }

    private static void collectCards(CharSequence text, List<Integer> digitAt, List<Span> spans) {
        int first = 0;
        while (first < digitAt.size()) {
            int cardEnd = longestCardEndingAtAGroupBoundary(text, digitAt, first);
            if (cardEnd < 0) {
                first = nextGroupStart(digitAt, first);
                continue;
            }
            spans.add(new Span(digitAt.get(first), digitAt.get(cardEnd) + 1));
            first = cardEnd + 1;
        }
    }

    private static int longestCardEndingAtAGroupBoundary(CharSequence text, List<Integer> digitAt, int first) {
        int last = Math.min(digitAt.size() - 1, first + MAX_CARD_DIGITS - 1);
        for (int end = last; end >= first + MIN_CARD_DIGITS - 1; end--) {
            boolean endsGroup = end == digitAt.size() - 1 || digitAt.get(end + 1) != digitAt.get(end) + 1;
            if (endsGroup && startsLikeACard(text, digitAt, first) && luhn(text, digitAt, first, end)) {
                return end;
            }
        }
        return -1;
    }

    /** 3 to 6 covers Visa, Mastercard, American Express, Discover, JCB, Diners, Maestro, UnionPay, Elo and Hipercard. */
    private static boolean startsLikeACard(CharSequence text, List<Integer> digitAt, int first) {
        char leading = text.charAt(digitAt.get(first));
        if (leading >= '3' && leading <= '6') {
            return true;
        }
        int prefix = 0;
        for (int i = first; i < first + 4; i++) {
            prefix = prefix * 10 + text.charAt(digitAt.get(i)) - '0';
        }
        boolean mastercard = prefix >= 2221 && prefix <= 2720;
        boolean rupay = prefix / 100 == 81 || prefix / 100 == 82;
        return mastercard || rupay;
    }

    private static int nextGroupStart(List<Integer> digitAt, int from) {
        int next = from + 1;
        while (next < digitAt.size() && digitAt.get(next) == digitAt.get(next - 1) + 1) {
            next++;
        }
        return next;
    }

    private static boolean luhn(CharSequence text, List<Integer> digitAt, int first, int last) {
        int sum = 0;
        boolean doubled = false;
        for (int i = last; i >= first; i--) {
            int digit = text.charAt(digitAt.get(i)) - '0';
            if (doubled) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            sum += digit;
            doubled = !doubled;
        }
        return sum % 10 == 0;
    }

    private record PatternDetector(String name, Pattern pattern) implements Detector {

        @Override
        public List<Span> find(CharSequence text) {
            List<Span> spans = new ArrayList<>();
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                if (matcher.end() > matcher.start()) {
                    spans.add(new Span(matcher.start(), matcher.end()));
                }
            }
            return spans;
        }
    }
}
