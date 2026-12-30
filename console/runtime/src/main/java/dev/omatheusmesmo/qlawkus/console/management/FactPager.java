package dev.omatheusmesmo.qlawkus.console.management;

import jakarta.ws.rs.core.UriBuilder;

import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import io.quarkus.qute.TemplateData;

/**
 * Where the shown facts are among the ones that match, with the links to the pages around them. A link keeps the
 * filter and is null when there is no such page.
 */
@TemplateData
public record FactPager(long from, long to, long total, String newer, String older) {

    public static FactPager of(FactPage page, FactQuery query) {
        long before = (long) page.page() * page.size();
        long to = before + page.facts().size();
        return new FactPager(page.facts().isEmpty() ? 0 : before + 1, to, page.total(),
                page.page() > 0 ? link(query, page.page() - 1) : null,
                to < page.total() ? link(query, page.page() + 1) : null);
    }

    private static String link(FactQuery query, int page) {
        return UriBuilder.fromPath("/console/memory")
                .queryParam("text", "{text}").queryParam("source", "{source}").queryParam("page", page)
                .build(query.text() == null ? "" : query.text(), query.source() == null ? "" : query.source())
                .toString();
    }
}
