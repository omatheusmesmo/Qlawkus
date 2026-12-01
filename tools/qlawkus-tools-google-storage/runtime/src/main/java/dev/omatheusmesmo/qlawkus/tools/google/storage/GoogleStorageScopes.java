package dev.omatheusmesmo.qlawkus.tools.google.storage;

import java.util.List;

/** OAuth2 scopes required by the Google Cloud Storage tool module. */
public final class GoogleStorageScopes {

    public static final String READ_WRITE = "https://www.googleapis.com/auth/devstorage.read_write";
    public static final List<String> ALL = List.of(READ_WRITE);

    private GoogleStorageScopes() {
    }
}
