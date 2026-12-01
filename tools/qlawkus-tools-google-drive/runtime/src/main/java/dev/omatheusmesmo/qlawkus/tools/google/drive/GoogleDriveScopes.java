package dev.omatheusmesmo.qlawkus.tools.google.drive;

import java.util.List;

/** OAuth2 scopes required by the Google Drive tool module. */
public final class GoogleDriveScopes {

    public static final String DRIVE = "https://www.googleapis.com/auth/drive";
    public static final List<String> ALL = List.of(DRIVE);

    private GoogleDriveScopes() {
    }
}
