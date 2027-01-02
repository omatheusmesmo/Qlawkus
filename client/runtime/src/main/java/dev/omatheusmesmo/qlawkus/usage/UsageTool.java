package dev.omatheusmesmo.qlawkus.usage;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.SortedMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.CostConfig;
import dev.omatheusmesmo.qlawkus.rest.UsageAdminResource;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.Toolkit;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;

/** Exposes stored model usage totals (tokens and estimated cost) by day, tier and origin as a read-only tool. */
@QlawTool
@Toolkit(name = "usage", description = "read the tokens and estimated cost of past model calls")
@ApplicationScoped
public class UsageTool {

    static final int MAX_OUTPUT_CHARS = 12_000;
    private static final int COST_DECIMALS = 4;

    private final UsageRecorder usage;
    private final String timezone;
    private final String currency;

    @Inject
    public UsageTool(UsageRecorder usage, AgentConfig agent, CostConfig cost) {
        this(usage, agent.timezone(), cost.currency());
    }

    UsageTool(UsageRecorder usage, String timezone, String currency) {
        this.usage = usage;
        this.timezone = timezone;
        this.currency = currency;
    }

    @ToolAccess(AccessClass.READ)
    @Tool("Read model usage totals (calls, input, cached, output tokens and estimated cost) by day, tier and origin. "
            + "Defaults to the last 30 days.")
    public String readUsage(
            @P(value = "Start date YYYY-MM-DD, inclusive", required = false) String from,
            @P(value = "End date YYYY-MM-DD, inclusive", required = false) String to) {
        LocalDate first;
        LocalDate last;
        try {
            last = to == null || to.isBlank() ? usage.today() : LocalDate.parse(to.strip());
            first = from == null || from.isBlank() ? last.minusDays(UsageAdminResource.DEFAULT_DAYS - 1L)
                    : LocalDate.parse(from.strip());
        } catch (DateTimeParseException badDate) {
            return "Error: from and to are dates such as 2027-01-31.";
        }
        long days = ChronoUnit.DAYS.between(first, last) + 1;
        if (days < 1 || days > UsageAdminResource.MAX_DAYS) {
            return "Error: The range from " + first + " to " + last + " must have 1 to "
                    + UsageAdminResource.MAX_DAYS + " days.";
        }
        return format(first, last, usage.between(first, last));
    }

    private String format(LocalDate first, LocalDate last, SortedMap<UsageKey, UsageTotals> found) {
        StringBuilder out = new StringBuilder();
        out.append("Usage ").append(first).append(" to ").append(last)
                .append(" (").append(timezone).append(", ").append(currency).append(')');
        if (found.isEmpty()) {
            return out.append("\nNo usage recorded in this range.").toString();
        }
        UsageTotals total = found.values().stream().reduce(UsageTotals.ZERO, UsageTotals::plus);
        out.append("\nTotal: calls=").append(total.calls())
                .append(", noUsage=").append(total.callsWithoutUsage())
                .append(", input=").append(total.inputTokens())
                .append(", cached=").append(total.cachedInputTokens())
                .append(", output=").append(total.outputTokens())
                .append(", priced=").append(total.pricedCalls())
                .append(", cost=").append(costText(total));
        int written = 0;
        int totalLines = found.size();
        for (Map.Entry<UsageKey, UsageTotals> entry : found.entrySet()) {
            String line = "\n" + formatLine(entry.getKey(), entry.getValue());
            String omittedNote = "\n[" + (totalLines - written) + " lines omitted]";
            if (out.length() + line.length() > MAX_OUTPUT_CHARS - omittedNote.length()) {
                out.append(omittedNote);
                return out.toString();
            }
            out.append(line);
            written++;
        }
        return out.toString();
    }

    private static String formatLine(UsageKey key, UsageTotals totals) {
        return key.day() + " | " + key.tier() + " | " + key.origin().label()
                + " | calls=" + totals.calls()
                + " | noUsage=" + totals.callsWithoutUsage()
                + " | input=" + totals.inputTokens()
                + " | cached=" + totals.cachedInputTokens()
                + " | output=" + totals.outputTokens()
                + " | priced=" + totals.pricedCalls()
                + " | cost=" + costText(totals);
    }

    private static String costText(UsageTotals totals) {
        if (totals.pricedCalls() == 0) {
            return "none";
        }
        BigDecimal scaled = totals.estimatedCost().setScale(COST_DECIMALS, RoundingMode.HALF_UP);
        return scaled.toPlainString();
    }
}
