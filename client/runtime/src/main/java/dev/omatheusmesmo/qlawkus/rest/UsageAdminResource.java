package dev.omatheusmesmo.qlawkus.rest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.CostConfig;
import dev.omatheusmesmo.qlawkus.usage.UsageKey;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;
import dev.omatheusmesmo.qlawkus.usage.UsageTotals;
import io.quarkus.runtime.annotations.RegisterForReflection;
import io.quarkus.security.Authenticated;

/** What the model calls used, by day, tier and origin. */
@Path("/api/admin/usage")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class UsageAdminResource {

    public static final int DEFAULT_DAYS = 30;
    public static final int MAX_DAYS = 366;

    private final UsageRecorder usage;
    private final AgentConfig agent;
    private final CostConfig cost;

    @Inject
    public UsageAdminResource(UsageRecorder usage, AgentConfig agent, CostConfig cost) {
        this.usage = usage;
        this.agent = agent;
        this.cost = cost;
    }

    /** {@code estimatedCost} is null when no call in the line had a price. */
    @RegisterForReflection
    public record Line(LocalDate day, String tier, String origin, long calls, long callsWithoutUsage, long inputTokens,
            long cachedInputTokens, long cacheWriteInputTokens, long outputTokens, long thinkingTokens, long pricedCalls,
            BigDecimal estimatedCost) {

        static Line of(LocalDate day, String tier, String origin, UsageTotals totals) {
            return new Line(day, tier, origin, totals.calls(), totals.callsWithoutUsage(), totals.inputTokens(),
                    totals.cachedInputTokens(), totals.cacheWriteInputTokens(), totals.outputTokens(),
                    totals.thinkingTokens(), totals.pricedCalls(),
                    totals.pricedCalls() == 0 ? null : totals.estimatedCost());
        }
    }

    @RegisterForReflection
    public record Usage(LocalDate from, LocalDate to, String timezone, String currency, Line total, List<Line> lines) {
    }

    @GET
    public Response usage(@QueryParam("from") String from, @QueryParam("to") String to) {
        try {
            LocalDate last = to == null ? usage.today() : LocalDate.parse(to);
            LocalDate first = from == null ? last.minusDays(DEFAULT_DAYS - 1L) : LocalDate.parse(from);
            long days = ChronoUnit.DAYS.between(first, last) + 1;
            if (days < 1 || days > MAX_DAYS) {
                return refused("The range from " + first + " to " + last + " must have 1 to " + MAX_DAYS + " days.");
            }
            return Response.ok(answer(first, last)).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
        } catch (DateTimeParseException e) {
            return refused("from and to are dates such as 2027-01-31.");
        }
    }

    private Usage answer(LocalDate from, LocalDate to) {
        SortedMap<UsageKey, UsageTotals> found = usage.between(from, to);
        UsageTotals total = found.values().stream().reduce(UsageTotals.ZERO, UsageTotals::plus);
        List<Line> lines = found.entrySet().stream().map(entry -> Line.of(entry.getKey().day(), entry.getKey().tier(),
                entry.getKey().origin().label(), entry.getValue())).toList();
        return new Usage(from, to, agent.timezone(), cost.currency(), Line.of(null, null, null, total), lines);
    }

    private static Response refused(String reason) {
        return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", reason)).build();
    }
}
