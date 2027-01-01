package dev.omatheusmesmo.qlawkus.triggers;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.tool.ToolResultCap;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parsed, allowlisted GitHub webhook event carrying only the few fields passed to the model inside the
 * untrusted block. Repository names are compared after explicit ASCII case folding ({@link Locale#ROOT}).
 */
record GithubEvent(String repository, String event, String checkName, String conclusion, String url, String comment) {

    static final int MAX_COMMENT_CHARS = 1000;

    private static final String CHECK_RUN = "check_run";
    private static final String REVIEW_COMMENT = "pull_request_review_comment";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static Optional<GithubEvent> parse(String eventHeader, byte[] body, List<String> allowedRepositories) {
        if (eventHeader == null || eventHeader.isBlank() || body == null || body.length == 0) {
            return Optional.empty();
        }
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (JacksonException malformed) {
            return Optional.empty();
        }
        if (root == null || !root.isObject()) {
            return Optional.empty();
        }
        String repository = text(root.path("repository"), "full_name");
        if (!isAllowed(repository, allowedRepositories)) {
            return Optional.empty();
        }
        String action = text(root, "action");
        return switch (eventHeader.strip()) {
            case CHECK_RUN -> parseCheckRun(repository, action, root.path(CHECK_RUN));
            case REVIEW_COMMENT -> parseReviewComment(repository, action, root.path("comment"));
            default -> Optional.empty();
        };
    }

    private static Optional<GithubEvent> parseCheckRun(String repository, String action, JsonNode checkRun) {
        if (!"completed".equals(action)) {
            return Optional.empty();
        }
        String conclusion = text(checkRun, "conclusion");
        if (!"failure".equals(conclusion)) {
            return Optional.empty();
        }
        return Optional.of(new GithubEvent(repository, CHECK_RUN, text(checkRun, "name"), conclusion,
                text(checkRun, "html_url"), null));
    }

    private static Optional<GithubEvent> parseReviewComment(String repository, String action, JsonNode comment) {
        if (!"created".equals(action)) {
            return Optional.empty();
        }
        String body = text(comment, "body");
        String cut = body == null ? null : ToolResultCap.truncate(body, MAX_COMMENT_CHARS);
        return Optional.of(new GithubEvent(repository, REVIEW_COMMENT, null, null, text(comment, "html_url"), cut));
    }

    String render() {
        StringBuilder out = new StringBuilder();
        line(out, "repository", repository);
        line(out, "event", event);
        line(out, "check", checkName);
        line(out, "conclusion", conclusion);
        line(out, "url", url);
        if (comment != null && !comment.isEmpty()) {
            out.append("comment:\n").append(comment);
        }
        return out.toString().stripTrailing();
    }

    private static void line(StringBuilder out, String key, String value) {
        if (value != null && !value.isBlank()) {
            out.append(key).append(": ").append(value).append('\n');
        }
    }

    private static boolean isAllowed(String repository, List<String> allowed) {
        if (allowed == null || allowed.isEmpty()) {
            return false;
        }
        String candidate = normalizeRepository(repository);
        if (candidate == null) {
            return false;
        }
        return allowed.stream()
                .map(GithubEvent::normalizeRepository)
                .anyMatch(candidate::equals);
    }

    private static String normalizeRepository(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private static String text(JsonNode parent, String field) {
        JsonNode node = parent.path(field);
        return node.isString() ? node.stringValue() : null;
    }
}
