package dev.omatheusmesmo.qlawkus.waiting;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** One existing owner endpoint that can settle or inspect a waiting item. */
@RegisterForReflection
public record WaitingAction(String name, String method, String path) {
}
