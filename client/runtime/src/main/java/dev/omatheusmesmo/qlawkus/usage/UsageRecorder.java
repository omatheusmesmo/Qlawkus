package dev.omatheusmesmo.qlawkus.usage;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.SortedMap;
import java.util.concurrent.Executor;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import org.eclipse.microprofile.context.ManagedExecutor;

import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.CostConfig;
import dev.omatheusmesmo.qlawkus.model.NormalizedTokenUsage;
import dev.omatheusmesmo.qlawkus.model.TokenUsageNormalizer;
import io.quarkiverse.langchain4j.cost.Cost;
import io.quarkiverse.langchain4j.cost.CostEstimatorService;
import io.quarkus.logging.Log;
import io.quarkus.runtime.ShutdownEvent;

/**
 * Counts every answer of a model tier. A call only adds to sums in memory, and a worker writes them, so neither a slow disk
 * nor a database that is down delays or fails an answer. Sums that could not be written stay and go with the next ones.
 */
@ApplicationScoped
public class UsageRecorder {

    private final UsageLog log;
    private final AgentDeliveryContext delivery;
    private final Clock clock;
    private final Executor worker;
    private final CostEstimatorService costs;
    private final CostConfig prices;
    private final TokenUsageNormalizer normalizer;
    private final Object writes = new Object();
    private Map<UsageKey, UsageTotals> pending = new HashMap<>();
    private boolean writing;
    private volatile Spent spent;

    @Inject
    public UsageRecorder(UsageLog log, AgentDeliveryContext delivery, AgentConfig agent, ManagedExecutor worker,
            CostEstimatorService costs, CostConfig prices, TokenUsageNormalizer normalizer) {
        this(log, delivery, Clock.system(ZoneId.of(agent.timezone())), worker, costs, prices, normalizer);
    }

    UsageRecorder(UsageLog log, AgentDeliveryContext delivery, Clock clock, Executor worker, CostEstimatorService costs,
            CostConfig prices) {
        this(log, delivery, clock, worker, costs, prices, TokenUsageNormalizer.defaults());
    }

    UsageRecorder(UsageLog log, AgentDeliveryContext delivery, Clock clock, Executor worker, CostEstimatorService costs,
            CostConfig prices, TokenUsageNormalizer normalizer) {
        this.log = log;
        this.delivery = delivery;
        this.clock = clock;
        this.worker = worker;
        this.costs = costs;
        this.prices = prices;
        this.normalizer = normalizer;
        this.spent = Spent.sinceTheStart(LocalDate.now(clock));
    }

    /** The origin of the call this thread is about to make. */
    public UsageOrigin origin() {
        return UsageOrigin.current(delivery);
    }

    /** Counts one answer. It never throws: the count must not cost the owner the answer. */
    public void answered(String tier, UsageOrigin origin, ChatModelResponseContext answer) {
        try {
            UsageTotals totals = totalsOf(answer);
            synchronized (this) {
                UsageKey key = new UsageKey(LocalDate.now(clock), tier, origin);
                pending.merge(key, totals, UsageTotals::plus);
                spent = spent.plus(key.day(), totals.estimatedCost());
                if (writing) {
                    return;
                }
                writing = true;
            }
            worker.execute(this::flush);
        } catch (RuntimeException e) {
            Log.warnf("A model call was not counted in the usage totals: %s", e.getClass().getSimpleName());
        }
    }

    /** The stored totals with what is still in memory. */
    public SortedMap<UsageKey, UsageTotals> between(LocalDate from, LocalDate to) {
        synchronized (writes) {
            SortedMap<UsageKey, UsageTotals> totals = log.between(from, to);
            synchronized (this) {
                addPending(totals, from, to);
            }
            return totals;
        }
    }

    private void addPending(Map<UsageKey, UsageTotals> totals, LocalDate from, LocalDate to) {
        pending.forEach((key, more) -> {
            if (!key.day().isBefore(from) && !key.day().isAfter(to)) {
                totals.merge(key, more, UsageTotals::plus);
            }
        });
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    ZoneId zone() {
        return clock.getZone();
    }

    /** What today and this month cost, from memory. */
    Spent spent() {
        return spent.on(today());
    }

    /**
     * Takes the stored totals of this month into {@link #spent()}. Nothing is written and no call is counted between the
     * read and the change, so no call is lost or counted twice.
     */
    void loadSpent() {
        synchronized (writes) {
            LocalDate today = today();
            SortedMap<UsageKey, UsageTotals> month = log.between(today.withDayOfMonth(1), today);
            synchronized (this) {
                addPending(month, today.withDayOfMonth(1), today);
                spent = Spent.of(today, month);
            }
        }
    }

    void onStop(@Observes ShutdownEvent stop) {
        flush();
    }

    private void flush() {
        synchronized (writes) {
            Map<LocalDate, Map<UsageKey, UsageTotals>> days = new HashMap<>();
            synchronized (this) {
                pending.forEach((key, totals) -> days.computeIfAbsent(key.day(), day -> new HashMap<>()).put(key, totals));
                pending = new HashMap<>();
                writing = false;
            }
            days.forEach(this::write);
        }
    }

    private void write(LocalDate day, Map<UsageKey, UsageTotals> increments) {
        try {
            log.add(increments);
        } catch (RuntimeException e) {
            synchronized (this) {
                increments.forEach((key, totals) -> pending.merge(key, totals, UsageTotals::plus));
            }
            Log.warnf("The usage of %s could not be saved (%s), so it is tried again with the next model call", day,
                    e.getClass().getSimpleName());
        }
    }

    private UsageTotals totalsOf(ChatModelResponseContext answer) {
        TokenUsage usage = answer.chatResponse().tokenUsage();
        if (usage == null) {
            return new UsageTotals(1, 1, 0, 0, 0, 0, 0, 0, BigDecimal.ZERO);
        }
        NormalizedTokenUsage normalized = normalizer.normalize(usage);
        Cost cost = prices.enabled() ? costs.estimate(answer) : null;
        boolean priced = cost != null && prices.currency().equals(cost.currencyCode());
        return new UsageTotals(1, 0, count(normalized.inputTokens()), count(normalized.cachedInputTokens()),
                count(normalized.cacheWriteInputTokens()), count(normalized.outputTokens()),
                count(normalized.thinkingTokens()), priced ? 1 : 0, priced ? cost.number() : BigDecimal.ZERO);
    }

    private static long count(Integer tokens) {
        return tokens == null ? 0 : tokens;
    }
}
