package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.dto.WorkspaceDiffView;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange;
import dev.omatheusmesmo.qlawkus.dto.WorkspaceFileChange.Status;

class ChangesViewTest {

    @Test
    void parsesHunksWithLineNumbersAndOmitsNoCountSingleLines() {
        String diff = """
                diff --git a/edited.txt b/edited.txt
                index 1111111..2222222 100644
                --- a/edited.txt
                +++ b/edited.txt
                @@ -1 +1,2 @@
                 one
                +two
                @@ -10,3 +11,2 @@ section
                 keep
                -gone
                 last
                \\ No newline at end of file
                """;
        WorkspaceDiffView raw = new WorkspaceDiffView("repo", List.of(
                new WorkspaceFileChange("edited.txt", null, Status.MODIFIED, false, diff, false)), false);

        ChangesView view = ChangesView.of(raw);

        assertEquals("repo", view.repository());
        assertFalse(view.truncated());
        assertEquals(1, view.files().size());
        ChangeFileView file = view.files().getFirst();
        assertEquals("edited.txt", file.path());
        assertEquals("Modified", file.statusLabel());
        assertEquals(1, file.added());
        assertEquals(1, file.removed());
        assertEquals(2, file.hunks().size());

        DiffHunkView first = file.hunks().getFirst();
        assertEquals("@@ -1 +1,2 @@", first.header());
        assertEquals(2, first.lines().size());
        assertEquals(new DiffLineView("context", " ", 1, 1, 1, "one", true), first.lines().get(0));
        assertEquals(new DiffLineView("added", "+", null, 2, 2, "two", true), first.lines().get(1));

        DiffHunkView second = file.hunks().getLast();
        assertEquals("@@ -10,3 +11,2 @@ section", second.header());
        assertEquals(4, second.lines().size());
        assertEquals(new DiffLineView("context", " ", 10, 11, 11, "keep", true), second.lines().get(0));
        assertEquals(new DiffLineView("removed", "-", 11, null, 11, "gone", true), second.lines().get(1));
        assertEquals(new DiffLineView("context", " ", 12, 12, 12, "last", true), second.lines().get(2));
        assertEquals(new DiffLineView("note", "", null, null, null, "\\ No newline at end of file", false),
                second.lines().get(3));
    }

    @Test
    void keepsMarkupRawSoTheTemplateEscapesItOnce() {
        String name = "<script>alert('file')</script>.txt";
        String diff = """
                diff --git a/x b/x
                --- a/x
                +++ b/x
                @@ -1 +1 @@
                -<img src=x onerror=alert(1)>
                +<script>alert('line')</script>
                """;
        WorkspaceDiffView raw = new WorkspaceDiffView("repo", List.of(
                new WorkspaceFileChange(name, "<old>", Status.RENAMED, false, diff, false)), false);

        ChangeFileView file = ChangesView.of(raw).files().getFirst();

        assertEquals(name, file.path());
        assertEquals("<old>", file.oldPath());
        assertEquals("Renamed", file.statusLabel());
        assertEquals("<img src=x onerror=alert(1)>", file.hunks().getFirst().lines().get(0).text());
        assertEquals("<script>alert('line')</script>", file.hunks().getFirst().lines().get(1).text());
    }

    @Test
    void keepsLinesFromATruncatedHunkAndFlagsTheFile() {
        String diff = """
                diff --git a/big.txt b/big.txt
                --- a/big.txt
                +++ b/big.txt
                @@ -1,5 +1,5 @@
                 first
                -old
                """;
        WorkspaceDiffView raw = new WorkspaceDiffView("repo", List.of(
                new WorkspaceFileChange("big.txt", null, Status.MODIFIED, false, diff, true)), true);

        ChangesView view = ChangesView.of(raw);
        ChangeFileView file = view.files().getFirst();

        assertTrue(view.truncated());
        assertTrue(file.truncated());
        assertEquals(1, file.hunks().size());
        assertEquals(2, file.hunks().getFirst().lines().size());
        assertEquals("old", file.hunks().getFirst().lines().getLast().text());
        assertNull(file.hunks().getFirst().lines().getLast().newLine());
    }

    @Test
    void parsesTwoPatchSectionsOfATypeChangeAndHandlesBinaryAndEmptyFiles() {
        String typeChanged = """
                diff --git a/kind b/kind
                deleted file mode 100644
                --- a/kind
                +++ /dev/null
                @@ -1 +0,0 @@
                -file
                diff --git a/kind b/kind
                new file mode 120000
                --- /dev/null
                +++ b/kind
                @@ -0,0 +1 @@
                +target
                """;
        WorkspaceDiffView raw = new WorkspaceDiffView("repo", List.of(
                new WorkspaceFileChange("kind", null, Status.TYPE_CHANGED, false, typeChanged, false),
                new WorkspaceFileChange("blob.bin", null, Status.MODIFIED, true, "Binary files differ\n", false),
                new WorkspaceFileChange("nested/", null, Status.UNTRACKED, false, "", false)), false);

        List<ChangeFileView> files = ChangesView.of(raw).files();

        assertEquals(2, files.get(0).hunks().size());
        assertEquals("file", files.get(0).hunks().getFirst().lines().getFirst().text());
        assertEquals("target", files.get(0).hunks().getLast().lines().getFirst().text());
        assertTrue(files.get(1).binary());
        assertTrue(files.get(1).hunks().isEmpty());
        assertTrue(files.get(2).empty());
        assertTrue(files.get(2).hunks().isEmpty());
    }

    @Test
    void handlesAddedAndDeletedFilesStartingAtZero() {
        String added = """
                diff --git a/new.txt b/new.txt
                new file mode 100644
                --- /dev/null
                +++ b/new.txt
                @@ -0,0 +1,2 @@
                +alpha
                +beta
                """;
        WorkspaceDiffView raw = new WorkspaceDiffView("repo", List.of(
                new WorkspaceFileChange("new.txt", null, Status.ADDED, false, added, false)), false);

        ChangeFileView file = ChangesView.of(raw).files().getFirst();

        assertEquals(2, file.added());
        assertEquals(0, file.removed());
        assertEquals(1, file.hunks().getFirst().lines().get(0).commentLine());
        assertEquals(2, file.hunks().getFirst().lines().get(1).commentLine());
        assertNull(file.hunks().getFirst().lines().get(0).oldLine());
    }

    @Test
    void aChangedLineThatLooksLikeAHeaderAndWindowsLineEndingsAreRead() {
        String diff = "@@ -1,2 +1,2 @@ section\r\n--- a/old\r\n+@@ -9 +9 @@\r\n keep\r\n@@ -20 +20 @@ more\r\n-x\r\n+y\r\n";
        WorkspaceDiffView raw = new WorkspaceDiffView("repo", List.of(
                new WorkspaceFileChange("dos.txt", null, Status.MODIFIED, false, diff, false)), false);

        List<DiffHunkView> hunks = ChangesView.of(raw).files().getFirst().hunks();

        assertEquals(2, hunks.size());
        assertEquals(List.of("removed", "added", "context"),
                hunks.getFirst().lines().stream().map(DiffLineView::kind).toList());
        assertEquals("@@ -9 +9 @@\r", hunks.getFirst().lines().get(1).text());
        assertEquals(20, hunks.getLast().lines().getFirst().oldLine());
    }
}
