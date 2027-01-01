package dev.omatheusmesmo.qlawkus.plan;

/**
 * One non-read tool call recorded while plan mode is on. Raw {@code arguments} stay in memory only and are
 * redacted and bounded whenever shown to the owner.
 */
public record PlanStep(int number, String tool, String arguments, String summary, boolean mayDiffer) {
}
