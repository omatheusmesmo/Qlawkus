package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

import jakarta.enterprise.context.ApplicationScoped;

import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import discord4j.discordjson.json.ApplicationCommandOptionChoiceData;

/**
 * What the {@code /approve}, {@code /deny}, {@code /crew status}, {@code /reset} and {@code /pause} slash commands mean, and
 * which
 * request ids the autocomplete offers. A slash command is never a decision by itself: it becomes the
 * plain {@code /approve <id>} or {@code /deny <id>} message (or an ordinary owner turn) from the user who
 * typed it, so the messaging allowlist and the compare-and-set in {@link ApprovalService} stay the only
 * gate. Autocomplete answers only an allowlisted user, so no request id leaks to anyone else.
 */
@ApplicationScoped
class DiscordSlashCommands {

    static final int MAX_CHOICES = 25;
    static final int MAX_LABEL = 100;
    static final String CREW_STATUS_TURN = "What is the status of the crews you started? Use your crewStatus tool and report briefly.";

    private static final String PROVIDER = "discord";
    private static final String ELLIPSIS = "...";
    private static final int SHORT_ID = 8;

    private final ApprovalService approvals;
    private final MessagingAuthService auth;

    DiscordSlashCommands(ApprovalService approvals, MessagingAuthService auth) {
        this.approvals = approvals;
        this.auth = auth;
    }

    /**
     * The {@code /approve} or {@code /deny} command for {@code id}, or an outcome that carries none: ignored
     * for a verb or id that is malformed (the allowlist is not asked), rejected for a user outside it.
     */
    DiscordApprovalButtons.Press decision(String verb, String id, String channelId, String userId) {
        if (!"approve".equals(verb) && !"deny".equals(verb)) {
            return ignored();
        }
        if (!ApprovalRequest.isValidId(id)) {
            return ignored();
        }
        return authorize(MessagingMessage.text(PROVIDER, channelId, userId, "/" + verb + " " + id));
    }

    /** The owner turn that asks the agent for the status of its crews. */
    DiscordApprovalButtons.Press crewStatus(String channelId, String userId) {
        return authorize(MessagingMessage.text(PROVIDER, channelId, userId, CREW_STATUS_TURN));
    }

    /** The plain {@code /reset} message, which clears this conversation without the model. */
    DiscordApprovalButtons.Press reset(String channelId, String userId) {
        return authorize(MessagingMessage.text(PROVIDER, channelId, userId, "/reset"));
    }

    /** The plain {@code /pause}, {@code /pause off} or {@code /pause status} message. */
    DiscordApprovalButtons.Press pause(String action, String channelId, String userId) {
        String command = action == null || action.isBlank() ? "/pause" : "/pause " + action.strip();
        return authorize(MessagingMessage.text(PROVIDER, channelId, userId, command));
    }

    /**
     * The plain {@code /note <crew> [worker] <text>} message, or ignored when {@code crew} or {@code text} is blank.
     */
    DiscordApprovalButtons.Press note(String crewId, String worker, String text, String channelId, String userId) {
        if (crewId == null || crewId.isBlank() || text == null || text.isBlank()) {
            return ignored();
        }
        String command = worker == null || worker.isBlank()
                ? "/note " + crewId.strip() + " " + text.strip()
                : "/note " + crewId.strip() + " " + worker.strip() + " " + text.strip();
        return authorize(MessagingMessage.text(PROVIDER, channelId, userId, command));
    }

    /**
     * The plain {@code /retry [<crew> <worker> [note]]} message, or ignored when only some of what it needs is there.
     */
    DiscordApprovalButtons.Press retry(String crewId, String worker, String note, String channelId, String userId) {
        boolean crew = crewId != null && !crewId.isBlank();
        boolean named = worker != null && !worker.isBlank();
        boolean noted = note != null && !note.isBlank();
        if (crew != named || (noted && !crew)) {
            return ignored();
        }
        String target = crew ? " " + crewId.strip() + " " + worker.strip() : "";
        String command = "/retry" + target + (noted ? " " + note.strip() : "");
        return authorize(MessagingMessage.text(PROVIDER, channelId, userId, command));
    }

    /**
     * The pending request ids of this conversation that match what the user has typed so far, empty for a
     * user outside the allowlist. Each label is one line of plain text no longer than Discord allows.
     */
    List<ApplicationCommandOptionChoiceData> suggestions(String typed, String channelId, String userId) {
        if (!auth.mayCommand(MessagingMessage.text(PROVIDER, channelId, userId, "/approve"))) {
            return List.of();
        }
        String needle = typed == null ? "" : typed.strip().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        return approvals.list().stream()
                .filter(request -> isOpenHere(request, channelId, now))
                .<ApplicationCommandOptionChoiceData> map(request -> ApplicationCommandOptionChoiceData.builder()
                        .name(label(request))
                        .value(request.id())
                        .build())
                .filter(choice -> matches(choice, needle))
                .limit(MAX_CHOICES)
                .toList();
    }

    private static boolean isOpenHere(ApprovalRequest request, String channelId, Instant now) {
        return request.status() == ApprovalStatus.PENDING
                && PROVIDER.equals(request.providerId())
                && channelId != null && channelId.equals(request.chatId())
                && request.expiresAt() != null && request.expiresAt().isAfter(now);
    }

    private static boolean matches(ApplicationCommandOptionChoiceData choice, String needle) {
        return needle.isEmpty()
                || String.valueOf(choice.value()).startsWith(needle)
                || choice.name().toLowerCase(Locale.ROOT).contains(needle);
    }

    static String label(ApprovalRequest request) {
        String summary = plain(request.preview());
        String subject = summary.isEmpty() ? "Run " + plain(request.toolName()) : plain(request.toolName()) + ": " + summary;
        String shortId = request.id().substring(0, Math.min(SHORT_ID, request.id().length()));
        return bounded(shortId + " " + subject);
    }

    private static String plain(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        boolean gap = false;
        for (int i = 0; i < text.length();) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isWhitespace(c) || Character.isISOControl(c) || isInvisibleFormat(c)) {
                gap = out.length() > 0;
                continue;
            }
            if (gap) {
                out.append(' ');
                gap = false;
            }
            out.appendCodePoint(c);
        }
        return out.toString();
    }

    private static boolean isInvisibleFormat(int codePoint) {
        return Character.getType(codePoint) == Character.FORMAT;
    }

    private static String bounded(String text) {
        if (text.length() <= MAX_LABEL) {
            return text;
        }
        int end = MAX_LABEL - ELLIPSIS.length();
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end) + ELLIPSIS;
    }

    private DiscordApprovalButtons.Press authorize(MessagingMessage command) {
        if (!auth.mayCommand(command)) {
            return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.REJECT, null);
        }
        return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.DECIDE, command);
    }

    private static DiscordApprovalButtons.Press ignored() {
        return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.IGNORE, null);
    }
}
