package dev.omatheusmesmo.qlawkus.tools.google.gmail;

import java.util.List;

/** OAuth2 scopes required by the Gmail tool module. */
public final class GoogleGmailScopes {

    public static final String MODIFY = "https://www.googleapis.com/auth/gmail.modify";
    public static final String READONLY = "https://www.googleapis.com/auth/gmail.readonly";
    public static final String SEND = "https://www.googleapis.com/auth/gmail.send";
    public static final List<String> ALL = List.of(MODIFY, READONLY, SEND);

    private GoogleGmailScopes() {
    }
}
