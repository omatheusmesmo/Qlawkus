package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

/** One unified diff hunk with its raw {@code @@} header and numbered lines. */
public record DiffHunkView(String header, List<DiffLineView> lines) {
}
