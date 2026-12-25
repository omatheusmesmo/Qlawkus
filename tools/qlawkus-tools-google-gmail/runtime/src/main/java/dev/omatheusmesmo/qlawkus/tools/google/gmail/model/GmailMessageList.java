package dev.omatheusmesmo.qlawkus.tools.google.gmail.model;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record GmailMessageList(
        List<GmailMessageRef> messages,
        String nextPageToken,
        int resultSizeEstimate) {

    public GmailMessageList {
        messages = messages != null ? messages : List.of();
    }
}
