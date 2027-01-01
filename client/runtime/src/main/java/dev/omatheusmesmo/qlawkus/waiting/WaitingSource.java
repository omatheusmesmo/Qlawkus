package dev.omatheusmesmo.qlawkus.waiting;

import java.util.List;

/**
 * One board that can hold work waiting for the owner. A source answers from memory or a small store
 * read, never with a model call. A source that throws is skipped by {@link WaitingList}.
 */
public interface WaitingSource {

    List<WaitingItem> waiting();
}
