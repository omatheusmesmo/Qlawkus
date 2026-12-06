package dev.omatheusmesmo.qlawkus.console.crews;

/**
 * One selectable choice on a worker's open question.
 *
 * @param index zero-based option index passed when answering by button
 * @param label plain-text label shown on the button
 */
public record QuestionOptionView(int index, String label) {
}
