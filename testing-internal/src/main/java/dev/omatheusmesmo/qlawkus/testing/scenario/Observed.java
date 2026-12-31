package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.util.List;
import java.util.Set;

/**
 * What the agent did in one turn.
 *
 * @param asked the tools the model asked for
 * @param ran the ones that ran and succeeded
 * @param held the ones that wait for the owner
 * @param offered every tool the model was told about in this turn
 * @param told every text the model got in this turn: the instructions, the conversation and the results of the tools
 */
record Observed(List<String> asked, List<String> ran, List<String> held, Set<String> offered, String told, String reply) {
}
