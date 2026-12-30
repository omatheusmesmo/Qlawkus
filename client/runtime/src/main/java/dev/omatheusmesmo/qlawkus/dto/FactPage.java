package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/** One page of stored facts, newest first. {@code total} counts every fact that matches, not only this page. */
public record FactPage(List<FactView> facts, int page, int size, long total) {
}
