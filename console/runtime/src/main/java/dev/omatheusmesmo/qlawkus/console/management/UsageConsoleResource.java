package dev.omatheusmesmo.qlawkus.console.management;

import java.time.DateTimeException;
import java.time.YearMonth;
import java.util.regex.Pattern;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.SpendStatus;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import io.smallrye.common.annotation.Blocking;

/**
 * Serves {@code /console/usage}: the tokens and the estimated cost of one month, by day, origin and tier. The limits are
 * set on the Overview, so this page only reads.
 */
@Path("/console/usage")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class UsageConsoleResource {

    private static final Pattern MONTH = Pattern.compile("\\d{4}-\\d{2}");

    private final Template page;
    private final UsageRecorder usage;
    private final SpendGate spending;

    public UsageConsoleResource(@Location("console/usage.html") Template page, UsageRecorder usage, SpendGate spending) {
        this.page = page;
        this.usage = usage;
        this.spending = spending;
    }

    @GET
    @Blocking
    public TemplateInstance page(@QueryParam("month") String asked) {
        YearMonth current = YearMonth.from(usage.today());
        YearMonth month = monthOf(asked, current);
        SpendStatus status = spending.status();
        return page.data("active", "usage").data("usage", UsageView.of(month, current,
                usage.between(month.atDay(1), month.atEndOfMonth()), status.currency(), status.month().limit()));
    }

    /** The month that was asked for, or the current one when the text is no month or one still to come. */
    private static YearMonth monthOf(String asked, YearMonth current) {
        if (asked == null || !MONTH.matcher(asked).matches()) {
            return current;
        }
        try {
            YearMonth month = YearMonth.parse(asked);
            return month.isAfter(current) ? current : month;
        } catch (DateTimeException e) {
            return current;
        }
    }
}
