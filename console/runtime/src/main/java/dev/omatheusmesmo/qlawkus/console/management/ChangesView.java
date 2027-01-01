package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

import dev.omatheusmesmo.qlawkus.dto.WorkspaceDiffView;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange.Status;

/** Turns the raw unified diffs of {@link WorkspaceDiffView} into structured hunks and numbered lines. */
public record ChangesView(String repository, List<ChangeFileView> files, boolean truncated) {

    public static ChangesView of(WorkspaceDiffView view) {
        List<ChangeFileView> files = view.files().stream().map(ChangesView::fileOf).toList();
        return new ChangesView(view.repository(), files, view.truncated());
    }

    private static ChangeFileView fileOf(WorkspaceFileChange change) {
        StatusMeta meta = statusMeta(change.status());
        String diff = change.diff() == null ? "" : change.diff();
        if (change.binary()) {
            return new ChangeFileView(change.path(), change.oldPath(), meta.label(), meta.tone(), true,
                    change.truncated(), false, 0, 0, List.of());
        }
        List<DiffHunkView> hunks = DiffHunkReader.read(diff);
        return new ChangeFileView(change.path(), change.oldPath(), meta.label(), meta.tone(), false,
                change.truncated(), hunks.isEmpty(), count(hunks, "added"), count(hunks, "removed"), hunks);
    }

    private static int count(List<DiffHunkView> hunks, String kind) {
        return (int) hunks.stream().flatMap(hunk -> hunk.lines().stream())
                .filter(line -> kind.equals(line.kind())).count();
    }

    private record StatusMeta(String label, String tone) {
    }

    private static StatusMeta statusMeta(Status status) {
        return switch (status) {
            case ADDED -> new StatusMeta("Added", "up");
            case DELETED -> new StatusMeta("Deleted", "danger");
            case RENAMED -> new StatusMeta("Renamed", "warn");
            case TYPE_CHANGED -> new StatusMeta("Type changed", "warn");
            case UNTRACKED -> new StatusMeta("Untracked", "accent");
            case MODIFIED -> new StatusMeta("Modified", "neutral");
        };
    }
}
