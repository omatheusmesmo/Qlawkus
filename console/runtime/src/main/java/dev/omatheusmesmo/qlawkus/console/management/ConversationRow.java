package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;

import dev.omatheusmesmo.qlawkus.dto.TranscriptHit;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import io.quarkus.qute.TemplateData;

/**
 * One message on {@code /console/conversations}. {@code conversation} is the title of the session it belongs to, or its
 * id when the session is gone, and {@code link} shows only that conversation. {@code said} is null for a message that
 * was saved without its date.
 */
@TemplateData
public record ConversationRow(String id, String speaker, boolean owner, String conversation, String link, TimeLabel said,
        boolean external, String text) {

    static ConversationRow from(TranscriptHit hit, String conversation, String link, ZoneId zone) {
        boolean owner = "user".equals(hit.role());
        return new ConversationRow(hit.id(), owner ? "You" : "Agent", owner, conversation, link,
                TimeLabel.of(hit.at(), zone), FactOrigin.EXTERNAL.value().equals(hit.origin()), hit.text());
    }
}
