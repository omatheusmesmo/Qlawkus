package dev.omatheusmesmo.qlawkus.console.management;

import java.time.Instant;
import java.util.List;

import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.cognition.MemoryAdminService;
import dev.omatheusmesmo.qlawkus.cognition.review.ContradictionDecisions;
import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * The memory management page. Reads directly from the client-side stores ({@link FactStore},
 * {@link EpisodicStore}) to render a rich view; the mutating actions (forget, review, curate, purge) are
 * driven from the page by HTMX against the existing {@code /api/admin/memory} endpoints, so this
 * resource only renders and never re-implements the admin logic.
 */
@Path("/console/memory")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class MemoryConsoleResource {

    private static final int PAGE_SIZE = 20;
    private static final int MAX_CONTRADICTIONS = 10;

    private final Template memory;
    private final Template facts;
    private final FactStore factStore;
    private final EpisodicStore episodicStore;
    private final ContradictionDecisions contradictions;

    public MemoryConsoleResource(@Location("console/memory.html") Template memory,
            @Location("console/memory-facts.html") Template facts,
            FactStore factStore,
            EpisodicStore episodicStore,
            ContradictionDecisions contradictions) {
        this.memory = memory;
        this.facts = facts;
        this.factStore = factStore;
        this.episodicStore = episodicStore;
        this.contradictions = contradictions;
    }

    /**
     * The page, or only its facts when a filter or a page link asks for them. A page that the browser restores from
     * its history is asked for through HTMX too, and needs the whole document. {@code fact} is the id of the only one
     * to show, as the chat links to what a reply was given.
     */
    @GET
    public TemplateInstance page(
            @QueryParam("text") @DefaultValue("") String text,
            @QueryParam("source") String source,
            @QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("fact") @DefaultValue("") String fact,
            @HeaderParam("HX-Request") boolean hxRequest,
            @HeaderParam("HX-History-Restore-Request") boolean restored) {
        FactQuery query = new FactQuery(Math.max(page, 0), PAGE_SIZE,
                text.substring(0, Math.min(text.length(), FactQuery.MAX_TEXT)), source);
        boolean onlyFact = MemoryAdminService.isFactId(fact);
        FactPage found = onlyFact ? pageOf(fact) : lastPageAtMost(query);
        if (hxRequest && !restored) {
            return withFacts(facts, found, query, onlyFact);
        }
        List<ContradictionRow> open = contradictions.open(MAX_CONTRADICTIONS + 1).stream()
                .map(ContradictionRow::from).toList();
        boolean filtered = onlyFact || query.text() != null || query.source() != null;
        return withFacts(memory, found, query, onlyFact)
                .data("active", "memory")
                .data("contradictions", open.stream().limit(MAX_CONTRADICTIONS).toList())
                .data("moreContradictions", open.size() > MAX_CONTRADICTIONS)
                .data("text", query.text() == null ? "" : query.text())
                .data("source", query.source() == null ? "" : query.source())
                .data("maxText", FactQuery.MAX_TEXT)
                .data("factCount", filtered ? factStore.list(new FactQuery(0, 1, null, null)).total() : found.total())
                .data("sources", factStore.listSources())
                .data("journals", episodicStore.listJournals())
                .data("journalCount", episodicStore.count());
    }

    private FactPage pageOf(String id) {
        List<FactView> one = factStore.get(id).stream().toList();
        return new FactPage(one, 0, PAGE_SIZE, one.size());
    }

    /** The page asked for, or the last one when forgetting a fact left the page asked for empty. */
    private FactPage lastPageAtMost(FactQuery query) {
        FactPage found = factStore.list(query);
        if (!found.facts().isEmpty() || found.total() == 0) {
            return found;
        }
        int last = (int) ((found.total() - 1) / query.size());
        return factStore.list(new FactQuery(last, query.size(), query.text(), query.source()));
    }

    private static TemplateInstance withFacts(Template template, FactPage page, FactQuery query, boolean onlyFact) {
        Instant now = Instant.now();
        List<FactRow> rows = page.facts().stream().map(fact -> FactRow.from(fact, now)).toList();
        return template
                .data("facts", rows)
                .data("onlyFact", onlyFact)
                .data("pager", FactPager.of(page, query))
                .data("expiredCount", rows.stream().filter(FactRow::expired).count());
    }
}
