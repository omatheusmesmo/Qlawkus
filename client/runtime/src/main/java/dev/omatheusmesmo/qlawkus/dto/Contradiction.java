package dev.omatheusmesmo.qlawkus.dto;

/**
 * Two stored facts that cannot both be true today. {@code one} is what the owner said when only one of the two is, and
 * the newer fact otherwise. The order decides nothing.
 */
public record Contradiction(FactView one, FactView other) {
}
