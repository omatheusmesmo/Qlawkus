package dev.omatheusmesmo.qlawkus.console;

import java.math.BigDecimal;
import java.math.RoundingMode;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.SpendStatus;

/** What the model calls cost against the limits of the owner, as the Overview shows it. */
@Named("consoleSpending")
@ApplicationScoped
public class ConsoleSpending {

    private final SpendGate spending;

    @Inject
    public ConsoleSpending(SpendGate spending) {
        this.spending = spending;
    }

    /** Without prices there is nothing to count, so the panel stays away. */
    public boolean isShown() {
        return spending.status().possible();
    }

    public boolean isChatStopped() {
        return spending.status().chatStopped();
    }

    public boolean isBackgroundStopped() {
        return spending.status().backgroundStopped();
    }

    public boolean isComplete() {
        return spending.status().complete();
    }

    public String getCurrency() {
        return spending.status().currency();
    }

    public String getDay() {
        return text(spending.status().day());
    }

    public String getMonth() {
        return text(spending.status().month());
    }

    public String getDayLimit() {
        return plain(spending.status().day().limit());
    }

    public String getMonthLimit() {
        return plain(spending.status().month().limit());
    }

    private String text(SpendStatus.Period period) {
        String spent = period.spent().setScale(2, RoundingMode.HALF_UP).toPlainString() + " " + getCurrency();
        return period.limit() == null ? spent
                : spent + " of " + plain(period.limit()) + " (" + period.percent() + "%)";
    }

    private static String plain(BigDecimal amount) {
        return amount == null ? "" : amount.toPlainString();
    }
}
