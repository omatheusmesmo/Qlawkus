package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.guard.canary.Canary;
import dev.omatheusmesmo.qlawkus.redaction.CredentialPatterns;

/**
 * Masks credentials in anything a command produced before it reaches the model, working memory,
 * transcripts or logs: every value passed through {@code qlawkus.shell.secret-env}, plus anything shaped
 * like a credential whether or not it is configured: GitHub, NVIDIA, OpenAI-style, Groq, Slack, Discord
 * and Telegram tokens, {@code Authorization}-style headers and bearer tokens, and credential query
 * parameters. Redaction stops accidental leaks, not a command that encodes the value on purpose.
 */
@ApplicationScoped
public class SecretRedactor {

    public static final String MASK = "[redacted]";

    static final int MIN_SECRET_LENGTH = 8;

    private static final Pattern CREDENTIAL_HEADER = Pattern.compile(
            "(?i)\\b(authorization|proxy-authorization|x-api-key|api-key|apikey|x-auth-token|x-telegram-bot-api-secret-token)\\b(\\s*[:=]\\s*)"
                    + "(?:(?:Bearer|Basic|Token)\\s+)?[^\\s,;&\"']+");

    private static final Pattern TELEGRAM_WEBHOOK_JSON = Pattern.compile("(\"secret_token\"\\s*:\\s*\")[A-Za-z0-9_-]+(\")");

    private static final Pattern CREDENTIAL_QUERY = Pattern.compile(
            "(?i)([?&](?:api[_-]?key|key|token|access_token|auth|secret|password|signature|sig)=)[^&\\s\"']+");

    private final ChildEnvironment childEnvironment;
    private final Canary canary;

    @Inject
    public SecretRedactor(ChildEnvironment childEnvironment, Canary canary) {
        this.childEnvironment = childEnvironment;
        this.canary = canary;
    }

    public SecretRedactor(ChildEnvironment childEnvironment) {
        this(childEnvironment, Canary.off());
    }

    public String redact(String text) {
        return canary.mask(redactOutput(text), MASK);
    }

    /** Like {@link #redact(String)}, and masks these values too. */
    public String redactWith(String text, Collection<String> values) {
        return redact(redact(text, values));
    }

    /**
     * For what a command printed and the model is about to read. It is {@link #redact} without the planted secret, which
     * has to reach the model to show that something is asking for it.
     */
    public String redactOutput(String text) {
        return redact(text, Stream.concat(childEnvironment.configuredSecrets().values().stream(),
                childEnvironment.formerSecrets().stream()).toList());
    }

    static String redact(String text, Collection<String> secrets) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = text;
        List<String> ordered = secrets.stream()
                .filter(Objects::nonNull)
                .filter(value -> value.length() >= MIN_SECRET_LENGTH && !value.isBlank())
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        for (String secret : ordered) {
            result = result.replace(secret, MASK);
        }
        result = CredentialPatterns.GITHUB_TOKEN.matcher(result).replaceAll(MASK);
        result = CREDENTIAL_HEADER.matcher(result).replaceAll("$1$2" + MASK);
        result = TELEGRAM_WEBHOOK_JSON.matcher(result).replaceAll("$1" + MASK + "$2");
        result = CredentialPatterns.BEARER.matcher(result).replaceAll("Bearer " + MASK);
        result = CREDENTIAL_QUERY.matcher(result).replaceAll("$1" + MASK);
        result = CredentialPatterns.TELEGRAM_URL_TOKEN.matcher(result).replaceAll(MASK);
        result = CredentialPatterns.PROVIDER_KEY.matcher(result).replaceAll(MASK);
        result = CredentialPatterns.DISCORD_TOKEN.matcher(result).replaceAll(MASK);
        return CredentialPatterns.TELEGRAM_TOKEN.matcher(result).replaceAll(MASK);
    }
}
