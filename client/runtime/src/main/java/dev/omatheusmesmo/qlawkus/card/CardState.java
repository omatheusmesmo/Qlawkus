package dev.omatheusmesmo.qlawkus.card;

/** The state a card shows. Each state has one status mark in {@code BrandMarks}. */
public enum CardState {
    WORKING,
    DONE,
    NEEDS_YOU,
    FAILED,
    WAITING
}
