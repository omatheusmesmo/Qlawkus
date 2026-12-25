package dev.omatheusmesmo.qlawkus.store.pg;

import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;

class MarkdownSessionStoreContractTest extends SessionStoreContract {

  @TempDir
  Path directory;

  @Override
  SessionStore store() {
    return new MarkdownSessionStore(directory.resolve(MarkdownSessionStore.DIRECTORY_NAME));
  }
}
