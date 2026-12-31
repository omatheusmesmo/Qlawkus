package dev.omatheusmesmo.qlawkus.cognition.review;

import jakarta.enterprise.context.ApplicationScoped;

import io.quarkus.arc.DefaultBean;

/** Without a model to ask, nothing tells a contradiction from two facts that are merely alike, so none is reported. */
@ApplicationScoped
@DefaultBean
public class NoContradictionJudge implements ContradictionJudge {

    @Override
    public boolean contradicts(String fact, String other) {
        return false;
    }
}
