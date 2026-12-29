package dev.omatheusmesmo.qlawkus.redaction;

import java.util.regex.Pattern;

/**
 * The shapes of credentials that are recognisable on their own, shared by every redactor so that a new token
 * format is taught once.
 */
public final class CredentialPatterns {

    public static final Pattern GITHUB_TOKEN = Pattern
            .compile("\\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{22,})\\b");

    public static final Pattern PROVIDER_KEY = Pattern.compile(
            "\\b(?:nvapi-[A-Za-z0-9_-]{16,}|sk-[A-Za-z0-9_-]{16,}|gsk_[A-Za-z0-9]{16,}|xox[abprs]-[A-Za-z0-9-]{10,})");

    public static final Pattern DISCORD_TOKEN = Pattern.compile(
            "\\b[MNO][A-Za-z0-9_-]{23,25}\\.[A-Za-z0-9_-]{6}\\.[A-Za-z0-9_-]{27,}\\b");

    public static final Pattern TELEGRAM_URL_TOKEN = Pattern.compile("(?<=/bot)\\d{6,}:[A-Za-z0-9_-]{30,}");

    public static final Pattern TELEGRAM_TOKEN = Pattern.compile("\\b\\d{8,12}:[A-Za-z0-9_-]{35}\\b");

    public static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{8,}");

    private CredentialPatterns() {
    }
}
