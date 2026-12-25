package dev.omatheusmesmo.qlawkus.store.pg;

import java.nio.file.Path;

import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;

class MarkdownSessionStoreContractTest extends SessionStoreContract {

    @TempDir
    Path directory;

    @Override
    SessionStore store() {
        return new MarkdownSessionStore(directory.resolve(MarkdownSessionStore.DIRECTORY_NAME));
    }
}
