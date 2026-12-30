package dev.omatheusmesmo.qlawkus.skill;

import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * Refuses a skill whose text only works once or only here: an id, a date, an address or a secret copied from the
 * conversation it was written in. Whatever is written as a placeholder passes. It guards what the agent writes, never
 * what the owner edits or installs.
 */
@ApplicationScoped
public class SkillContentGuard {

    /** Ids of chats, channels and messages have at least this many digits. */
    private static final Pattern LONG_NUMBER = Pattern.compile("\\d{17}");

    /** Not the date that names the version of an API, which is the same for everyone. */
    private static final Pattern ISO_DATE = Pattern.compile("(?i)(?<!version\\W{1,6})\\b(?:19|20)\\d{2}-\\d{2}-\\d{2}\\b");
    private static final Pattern SLASH_DATE = Pattern.compile("\\b\\d{1,2}/\\d{1,2}/(?:19|20)\\d{2}\\b");
    private static final String MONTH = "(?:jan|feb|fev|mar|apr|abr|may|mai|jun|jul|aug|ago|sep|set|oct|out|nov|dec|dez)\\p{L}*";
    private static final Pattern DAY_AND_MONTH = Pattern
            .compile("(?i)\\b\\d{1,2}(?:th|st|nd|rd)? (?:de |of )?" + MONTH + ",? (?:de )?(?:19|20)\\d{2}\\b");
    private static final Pattern MONTH_AND_DAY = Pattern
            .compile("(?i)\\b" + MONTH + " \\d{1,2}(?:th|st|nd|rd)?,? (?:19|20)\\d{2}\\b");

    private static final Pattern EMAIL = Pattern.compile("([\\w.+-]+)@([\\w-][\\w.-]*[\\w-])");
    private static final Pattern RESERVED_DOMAIN = Pattern
            .compile("(?i)(?:.*\\.)?(?:example\\.(?:com|org|net)|test|example|invalid)");
    private static final Pattern NAMED_DOMAIN = Pattern.compile(".*\\.\\p{L}{2,}");

    private static final Pattern WEB_ADDRESS = Pattern.compile("https?://\\S+");

    /** A value this long in a query is a token, a cursor or an id, and not an option such as {@code format=json}. */
    private static final int LONG_QUERY_VALUE = 20;

    private static final String PLACEHOLDER = "(?:<[^<>@/\\n]{1,80}>|\\$\\{?\\w+\\}?|\\{\\{?[\\w. -]{1,80}\\}\\}?)";
    private static final Pattern PLACEHOLDERS = Pattern.compile("(?i)(?:(?:Bearer|Basic|Token)\\s+)?" + PLACEHOLDER);

    /** Ends a value for {@link SecretRedactor}, so what stood for one is not taken for it. */
    private static final String NOTHING = "\"";

    private final SecretRedactor redactor;

    @Inject
    public SkillContentGuard(SecretRedactor redactor) {
        this.redactor = redactor;
    }

    /**
     * Why {@code skill} cannot be kept, for the model that wrote it, or empty when it can. It says what kind of text it
     * is and never repeats it, so it can be logged.
     */
    public Optional<String> refusal(Skill skill) {
        String text = (skill.description() == null ? "" : skill.description()) + "\n"
                + (skill.body() == null ? "" : skill.body());
        String filledIn = PLACEHOLDERS.matcher(text).replaceAll(NOTHING);
        return Stream.of(
                found(LONG_NUMBER.matcher(text).find(), "a long number, such as the id of a chat or a message", "<channel-id>"),
                found(holdsADate(text), "a calendar date", "<date>"),
                found(any(EMAIL, text, SkillContentGuard::isSomeonesEmail), "an email address", "<recipient>"),
                found(any(WEB_ADDRESS, filledIn, SkillContentGuard::isOneOffAddress),
                        "a web address with a login or a long value in its query", "<cursor>"),
                found(!redactor.redact(filledIn).equals(filledIn), "a secret", "<token>"))
                .flatMap(Optional::stream).findFirst();
    }

    private static Optional<String> found(boolean found, String what, String placeholder) {
        return found
                ? Optional.of("the skill holds " + what + ". It has to work the next time too: write a placeholder such as "
                        + placeholder + " and say in the steps where the value comes from.")
                : Optional.empty();
    }

    private static boolean holdsADate(String text) {
        return Stream.of(ISO_DATE, SLASH_DATE, DAY_AND_MONTH, MONTH_AND_DAY).anyMatch(date -> date.matcher(text).find());
    }

    private static boolean any(Pattern pattern, String text, Predicate<MatchResult> test) {
        return pattern.matcher(text).results().anyMatch(test);
    }

    /** Not {@code git@host}, which is how every clone address starts, nor a version such as {@code tool@1.2.3}. */
    private static boolean isSomeonesEmail(MatchResult email) {
        return !email.group(1).equals("git") && NAMED_DOMAIN.matcher(email.group(2)).matches()
                && !RESERVED_DOMAIN.matcher(email.group(2)).matches();
    }

    private static boolean isOneOffAddress(MatchResult found) {
        String address = found.group().substring(found.group().indexOf("//") + 2);
        String host = address.split("[/?#]", 2)[0];
        if (host.contains("@") && !host.contains(NOTHING)) {
            return true;
        }
        int query = address.indexOf('?');
        return query >= 0 && Stream.of(address.substring(query + 1).split("[&#]"))
                .map(option -> option.substring(option.indexOf('=') + 1))
                .anyMatch(value -> value.length() >= LONG_QUERY_VALUE && !value.contains(NOTHING));
    }
}
