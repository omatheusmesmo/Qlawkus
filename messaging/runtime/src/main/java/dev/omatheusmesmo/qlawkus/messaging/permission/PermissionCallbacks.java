package dev.omatheusmesmo.qlawkus.messaging.permission;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.permission.PermissionPresets;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/** Turns an inline permission control into the same allowlisted text command the owner can type. */
public final class PermissionCallbacks {

    private static final String PREFIX = "qp";
    private static final Pattern GROUP = Pattern.compile("[A-Za-z0-9_.-]{1,48}");

    private PermissionCallbacks() {
    }

    /** Telegram limits callback data to 64 bytes; the group bound keeps this payload below that limit. */
    public static Optional<String> cellPayload(String group, String operation) {
        if (group == null || !GROUP.matcher(group).matches()
                || AccessClassParse.parse(operation).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(PREFIX + ":c:" + group + ":" + operation.toLowerCase(Locale.ROOT));
    }

    public static Optional<String> presetPayload(String preset) {
        return PermissionPresets.find(preset).map(ignored -> PREFIX + ":p:" + preset.toLowerCase(Locale.ROOT));
    }

    /** The text command for a valid payload, or empty for an unknown or malformed button. */
    public static Optional<MessagingMessage> toCommand(String providerId, String chatId, String userId, String data) {
        if (data == null) {
            return Optional.empty();
        }
        String[] parts = data.split(":", -1);
        if (parts.length == 4 && PREFIX.equals(parts[0]) && "c".equals(parts[1])
                && GROUP.matcher(parts[2]).matches() && AccessClassParse.parse(parts[3]).isPresent()) {
            String operation = parts[3].toLowerCase(Locale.ROOT);
            return Optional.of(MessagingMessage.text(providerId, chatId, userId,
                    "/permissions cycle " + parts[2] + " " + operation));
        }
        if (parts.length == 3 && PREFIX.equals(parts[0]) && "p".equals(parts[1])
                && PermissionPresets.find(parts[2]).isPresent()) {
            return Optional.of(MessagingMessage.text(providerId, chatId, userId,
                    "/permissions preset " + parts[2].toLowerCase(Locale.ROOT)));
        }
        return Optional.empty();
    }

    private static final class AccessClassParse {
        private AccessClassParse() {
        }

        static Optional<AccessClass> parse(String value) {
            if (value == null) {
                return Optional.empty();
            }
            try {
                return Optional.of(AccessClass.valueOf(value.strip().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException failure) {
                return Optional.empty();
            }
        }
    }
}
