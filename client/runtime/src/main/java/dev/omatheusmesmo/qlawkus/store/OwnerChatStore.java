package dev.omatheusmesmo.qlawkus.store;

import java.util.List;

import dev.omatheusmesmo.qlawkus.task.OwnerChat;

public interface OwnerChatStore {

    void save(OwnerChat chat);

    List<OwnerChat> loadAll();

    /** Checks whether the backend can save chats without recording a destination. */
    void verifyWritable();
}
