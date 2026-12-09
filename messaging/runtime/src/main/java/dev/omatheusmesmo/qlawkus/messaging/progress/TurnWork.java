package dev.omatheusmesmo.qlawkus.messaging.progress;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/**
 * What a turn asked its tools to do, counted from the model's own requests: how many tools, how many of them could
 * change something (any class other than {@link AccessClass#READ}), the last of those, and the most consequential
 * class among all of them. A turn that asked for no tool has {@code highest} {@link AccessClass#READ}.
 */
public record TurnWork(int calls, int changing, String lastChanging, AccessClass highest) {

    public static final TurnWork NONE = new TurnWork(0, 0, null, AccessClass.READ);

    /** Whether the turn may have changed something, so running it again could do it twice. */
    public boolean mayHaveChangedSomething() {
        return changing > 0;
    }
}
