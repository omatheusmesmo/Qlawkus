package dev.omatheusmesmo.qlawkus.permission;

/**
 * Two distinct sessions allowed to message each other in either direction until either session closes.
 */
public record SessionPair(String first, String second) implements Comparable<SessionPair> {

    public SessionPair {
        if (first == null || first.isBlank() || second == null || second.isBlank()) {
            throw new IllegalArgumentException("both session ids must be present");
        }
        String a = first.strip();
        String b = second.strip();
        if (a.equals(b)) {
            throw new IllegalArgumentException("a session cannot be paired with itself");
        }
        if (a.compareTo(b) <= 0) {
            first = a;
            second = b;
        } else {
            first = b;
            second = a;
        }
    }

    public static SessionPair of(String first, String second) {
        return new SessionPair(first, second);
    }

    public boolean involves(String sessionId) {
        return first.equals(sessionId) || second.equals(sessionId);
    }

    @Override
    public int compareTo(SessionPair other) {
        int byFirst = first.compareTo(other.first);
        return byFirst != 0 ? byFirst : second.compareTo(other.second);
    }
}
