package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

/** One changed file prepared for the console diff view. All strings stay raw for Qute escaping. */
public record ChangeFileView(String path, String oldPath, String statusLabel, String statusTone, boolean binary,
        boolean truncated, boolean empty, int added, int removed, List<DiffHunkView> hunks) {
}
