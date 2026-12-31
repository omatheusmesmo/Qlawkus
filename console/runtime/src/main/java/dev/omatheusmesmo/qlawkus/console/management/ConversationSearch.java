package dev.omatheusmesmo.qlawkus.console.management;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.ws.rs.core.UriBuilder;

import io.quarkus.qute.TemplateData;

/** What the owner typed on {@code /console/conversations} without the spaces around it, also when it cannot be searched for. */
@TemplateData
public record ConversationSearch(String text, String from, String to, String role, String session) {

    private static final String PAGE = "/console/conversations";
    private static final String EXPORT = "/api/admin/memory/transcripts/export";

    public ConversationSearch {
        text = given(text);
        from = given(from);
        to = given(to);
        role = given(role);
        session = given(session);
    }

    /** Whether anything narrows the list. */
    public boolean isNarrowed() {
        return !(text + from + to + role + session).isEmpty();
    }

    /** The link to the document with these messages, or null while a day is missing. */
    public String getExport() {
        return from.isEmpty() || to.isEmpty() ? null : link(EXPORT, Map.of());
    }

    public String getFirstPage() {
        return link(PAGE, Map.of());
    }

    String after(String cursor) {
        return link(PAGE, Map.of("cursor", cursor));
    }

    String within(String conversation) {
        return new ConversationSearch(text, from, to, role, conversation).getFirstPage();
    }

    /** The link to every conversation again, with the rest of the search. */
    public String getEverywhere() {
        return within("");
    }

    private String link(String path, Map<String, String> more) {
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("q", text);
        parameters.put("from", from);
        parameters.put("to", to);
        parameters.put("role", role);
        parameters.put("session", session);
        parameters.putAll(more);
        parameters.values().removeIf(String::isEmpty);
        UriBuilder link = UriBuilder.fromPath(path);
        parameters.keySet().forEach(name -> link.queryParam(name, "{" + name + "}"));
        return link.buildFromMap(parameters).toString();
    }

    private static String given(String text) {
        return text == null ? "" : text.strip();
    }
}
