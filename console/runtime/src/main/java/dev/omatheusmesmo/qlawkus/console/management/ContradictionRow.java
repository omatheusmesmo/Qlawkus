package dev.omatheusmesmo.qlawkus.console.management;

import java.time.Instant;
import java.util.List;

import dev.omatheusmesmo.qlawkus.dto.Contradiction;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import io.quarkus.qute.TemplateData;

/** Two facts on {@code /console/memory} that wait for the owner, each with the one that keeping it forgets. */
@TemplateData
public record ContradictionRow(String one, String other, List<Choice> choices) {

    /** The fact to keep, and the one that goes then. */
    @TemplateData
    public record Choice(FactRow kept, FactRow forgotten) {
    }

    public static ContradictionRow from(Contradiction pair) {
        FactRow one = row(pair.one());
        FactRow other = row(pair.other());
        return new ContradictionRow(one.id(), other.id(), List.of(new Choice(one, other), new Choice(other, one)));
    }

    private static FactRow row(FactView fact) {
        return FactRow.from(fact, Instant.now());
    }
}
