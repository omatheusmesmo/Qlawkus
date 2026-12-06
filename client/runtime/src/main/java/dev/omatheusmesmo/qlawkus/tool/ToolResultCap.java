package dev.omatheusmesmo.qlawkus.tool;

/**
 * Caps the number of characters a tool returns for the active turn. Non-crew turns keep each tool's
 * own limit; the specialists extension lowers it for crew workers so tool-loop history stays within budget.
 */
@FunctionalInterface
public interface ToolResultCap {

    ToolResultCap NONE = toolMaxChars -> toolMaxChars;

    int cap(int toolMaxChars);

    /**
     * Truncates {@code text} to fit within {@code budget} characters, appending a marker reporting how
     * many characters were left out.
     */
    static String truncate(String text, int budget) {
        if (text == null || budget <= 0) {
            return "";
        }
        if (text.length() <= budget) {
            return text;
        }
        int kept = Math.max(0, budget - truncationMarker(text.length()).length());
        String marker = truncationMarker(text.length() - kept);
        while (kept > 0 && kept + marker.length() > budget) {
            kept = Math.max(0, budget - marker.length());
            marker = truncationMarker(text.length() - kept);
        }
        if (kept > 0 && Character.isHighSurrogate(text.charAt(kept - 1))) {
            kept--;
            marker = truncationMarker(text.length() - kept);
        }
        if (marker.length() > budget) {
            return text.substring(0, budget);
        }
        return text.substring(0, kept) + marker;
    }

    private static String truncationMarker(int left) {
        return "\n[truncated] (cut, " + left + " characters left)";
    }
}
