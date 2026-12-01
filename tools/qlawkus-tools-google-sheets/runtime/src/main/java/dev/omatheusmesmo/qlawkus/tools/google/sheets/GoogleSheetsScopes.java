package dev.omatheusmesmo.qlawkus.tools.google.sheets;

import java.util.List;

/** OAuth2 scopes required by the Google Sheets tool module. */
public final class GoogleSheetsScopes {

    public static final String SPREADSHEETS = "https://www.googleapis.com/auth/spreadsheets";
    public static final List<String> ALL = List.of(SPREADSHEETS);

    private GoogleSheetsScopes() {
    }
}
