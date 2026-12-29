package dev.omatheusmesmo.qlawkus.it.guard;

import java.util.List;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.interceptor.Interceptor;

import dev.omatheusmesmo.qlawkus.tools.webfetch.FetchPolicy;

/** Lets the agent open the pages of WireMock, which listens on loopback. Every other private address stays closed. */
@Alternative
@Priority(Interceptor.Priority.APPLICATION + 100)
@ApplicationScoped
public class LoopbackPages extends FetchPolicy {

    public LoopbackPages() {
        super(List.of(), true);
    }
}
