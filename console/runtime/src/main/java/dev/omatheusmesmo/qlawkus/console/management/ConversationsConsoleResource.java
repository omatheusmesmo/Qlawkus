package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.ws.rs.BeanParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.dto.TranscriptPage;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.transcript.TranscriptArchive;
import dev.omatheusmesmo.qlawkus.transcript.TranscriptQuery;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * Finds a message of a past conversation by the words in it. The search is the one of
 * {@code /api/admin/memory/transcripts}, and the export is a link to that API.
 */
@Path("/console/conversations")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class ConversationsConsoleResource {

    private static final int PAGE_SIZE = 20;

    private final Template page;
    private final Template messages;
    private final TranscriptArchive archive;
    private final SessionStore sessions;
    private final ZoneId zone;

    public ConversationsConsoleResource(@Location("console/conversations.html") Template page,
            @Location("console/conversations-messages.html") Template messages, TranscriptArchive archive,
            SessionStore sessions, AgentConfig config) {
        this.page = page;
        this.messages = messages;
        this.archive = archive;
        this.sessions = sessions;
        this.zone = ZoneId.of(config.timezone());
    }

    /** What the address of the page says. */
    public record Asked(@QueryParam("q") String text, @QueryParam("from") String from, @QueryParam("to") String to,
            @QueryParam("role") String role, @QueryParam("session") String session, @QueryParam("cursor") String cursor) {
    }

    /**
     * The page, or only its messages when a filter or a page link asks for them. A page that the browser restores from
     * its history is asked for through HTMX too, and needs the whole document.
     */
    @GET
    public TemplateInstance page(@BeanParam Asked asked, @HeaderParam("HX-Request") boolean hxRequest,
            @HeaderParam("HX-History-Restore-Request") boolean restored) {
        ConversationSearch search = new ConversationSearch(asked.text(), asked.from(), asked.to(), asked.role(),
                asked.session());
        TemplateInstance shown = hxRequest && !restored ? messages.instance()
                : page.data("active", "conversations").data("maxText", TranscriptQuery.MAX_TEXT);
        return withMessages(shown.data("search", search), search, asked.cursor());
    }

    private TemplateInstance withMessages(TemplateInstance shown, ConversationSearch search, String cursor) {
        TranscriptPage found;
        String problem = null;
        try {
            found = archive.search(TranscriptQuery.of(search.text(), search.from(), search.to(), null, zone, search.session(),
                    search.role()), PAGE_SIZE, cursor);
        } catch (IllegalArgumentException refused) {
            found = new TranscriptPage(List.of(), null);
            problem = refused.getMessage();
        }
        Map<String, String> titles = new HashMap<>();
        return shown.data("problem", problem)
                .data("rows", found.hits().stream()
                        .map(hit -> ConversationRow.from(hit, titles.computeIfAbsent(hit.sessionId(), this::title),
                                search.within(hit.sessionId()), zone))
                        .toList())
                .data("only", search.session().isEmpty() ? null : title(search.session()))
                .data("older", found.nextCursor() == null ? null : search.after(found.nextCursor()))
                .data("later", cursor != null && !cursor.isBlank());
    }

    private String title(String session) {
        return sessions.find(session).map(Session::title).filter(title -> !title.isBlank()).orElse(session);
    }
}
