package dev.omatheusmesmo.qlawkus.session;

import java.util.regex.Pattern;

/**
 * Which ids a backend can store. The id is a file name in the markdown store and a primary key in PostgreSQL,
 * so it starts with a letter or digit, holds only letters, digits, dots, underscores and hyphens, and is at most
 * 160 characters. That keeps every id inside its directory and matches the {@code session} table's check.
 */
public final class SessionIds {

    private static final Pattern STORABLE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,159}");

    private SessionIds() {
    }

    public static boolean isStorable(String id) {
        return id != null && STORABLE.matcher(id).matches();
    }
}
