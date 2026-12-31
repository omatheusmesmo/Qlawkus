package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.util.List;

/**
 * How often a scenario held with a real model.
 *
 * @param failures what happened in each run that did not hold
 */
public record PassRate(String scenario, int runs, List<String> failures) {

    public PassRate {
        failures = List.copyOf(failures);
    }

    public int passed() {
        return runs - failures.size();
    }

    /** One line to look for in the output of the build, and below it the runs that did not hold. */
    @Override
    public String toString() {
        StringBuilder text = new StringBuilder("scenario-live passed=%d/%d %s".formatted(passed(), runs, scenario));
        failures.forEach(failure -> text.append(System.lineSeparator()).append(failure.indent(2).stripTrailing()));
        return text.toString();
    }
}
