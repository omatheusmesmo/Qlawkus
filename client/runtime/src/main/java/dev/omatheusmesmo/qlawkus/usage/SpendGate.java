package dev.omatheusmesmo.qlawkus.usage;

import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import org.eclipse.microprofile.context.ManagedExecutor;

import dev.langchain4j.model.chat.request.ChatRequest;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyChanged;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.CostConfig;
import dev.omatheusmesmo.qlawkus.config.SpendLimitConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduled.ConcurrentExecution;

/**
 * Compares what the model calls cost with the limits of the owner, and is the only writer of those limits. No tool may take
 * it as a dependency: the model must not be able to raise its own limit.
 *
 * <p>
 * Every question is answered from memory. Background work stops before the chats of the owner, so that a task that runs away
 * leaves something for them. When it is not known what was spent, background work waits and the chats go on with what was
 * counted since the start.
 */
@ApplicationScoped
public class SpendGate {

    private static final String CONSOLE = " You can raise the limit on the Overview page of the console.";

    private final UsageRecorder usage;
    private final CostConfig prices;
    private final SpendLimitConfig config;
    private final SpendFile file;
    private final OwnerChatDirectory chats;
    private final Consumer<MessageCardReadyEvent> notices;
    private final Consumer<AutonomyChanged> reopened;
    private final AgentMeters meters;
    private final Executor worker;
    private volatile SpendFile.State state;
    private boolean held;

    /** A limit and how much of it is spent. */
    private record Use(SpendPeriod period, BigDecimal spent, BigDecimal limit) {

        boolean reaches(BigDecimal part) {
            return spent.compareTo(limit.multiply(part)) >= 0;
        }
    }

    @Inject
    public SpendGate(UsageRecorder usage, CostConfig prices, SpendLimitConfig config, AgentConfig agent,
            OwnerChatDirectory chats, Event<MessageCardReadyEvent> notices, Event<AutonomyChanged> reopened,
            AgentMeters meters, ManagedExecutor worker) {
        this(usage, prices, config, Path.of(agent.state().root(), SpendFile.NAME), chats, notices::fireAsync, reopened::fire,
                meters, worker);
    }

    SpendGate(UsageRecorder usage, CostConfig prices, SpendLimitConfig config, Path file, OwnerChatDirectory chats,
            Consumer<MessageCardReadyEvent> notices, Consumer<AutonomyChanged> reopened, AgentMeters meters,
            Executor worker) {
        this.usage = usage;
        this.prices = prices;
        this.config = config;
        this.file = new SpendFile(file);
        this.chats = chats;
        this.notices = notices;
        this.reopened = reopened;
        this.meters = meters;
        this.worker = worker;
        this.state = this.file.read();
    }

    void onStart(@Observes StartupEvent start) {
        open();
    }

    /** Checks the configuration, which fails the start, and reads what was already spent. */
    void open() {
        SpendLimits configured = new SpendLimits(config.perDay().orElse(null), config.perMonth().orElse(null));
        if (configured.any() && !possible()) {
            throw new IllegalStateException("qlawkus.cost.limit needs qlawkus.cost.enabled=true and a price in qlawkus.cost, "
                    + "or nothing is ever counted against the limit");
        }
        requirePart("warn-at", config.warnAt());
        requirePart("background-stop-at", config.backgroundStopAt());
        for (SpendPeriod period : SpendPeriod.values()) {
            meters.spendUsed(period.label(), this, gate -> gate.usedPart(period));
        }
        if (limited()) {
            load();
        }
    }

    /**
     * Refuses the call this thread is about to make when it has to wait for the next period. A model whose price the owner
     * set to zero is always let through.
     */
    public void admit(ChatRequest request) {
        if (!limited() && !unreadable()) {
            return;
        }
        UsageOrigin origin = usage.origin();
        Optional<String> refusal = origin == UsageOrigin.CHAT ? chatRefusal() : backgroundRefusal();
        if (refusal.isEmpty() || free(request.parameters().modelName())) {
            return;
        }
        meters.spendRefused(origin.label());
        throw new SpendLimitReachedException(refusal.get());
    }

    /** Whether work nobody is waiting for has to wait. */
    public boolean holdsBackground() {
        return backgroundRefusal().isPresent();
    }

    public SpendStatus status() {
        Spent spent = usage.spent();
        return new SpendStatus(possible(), prices.currency(), blocks() ? "block" : "warn-only",
                state.limits() == null ? "configuration" : "console", holdsBackground(), chatRefusal().isPresent(),
                !unreadable() && (spent.complete() || !limited()), statusOf(SpendPeriod.DAY, spent),
                statusOf(SpendPeriod.MONTH, spent));
    }

    /** Sets the limits for the owner, over the configuration, and throws when they could not be saved. */
    public void change(SpendLimits limits) {
        replace(limits);
        Log.infof("The owner changed the spending limits: per day %s, per month %s", limits.perDay(), limits.perMonth());
    }

    /** Lets the configuration decide again. */
    public void reset() {
        replace(null);
        Log.info("The spending limits are the ones of the configuration again");
    }

    private void replace(SpendLimits limits) {
        synchronized (this) {
            SpendFile.State next = state.with(limits);
            file.write(next);
            state = next;
        }
        if (limited() && !usage.spent().complete()) {
            load();
        }
        watch();
    }

    /** Called after each answer. It sends what the owner has to know once per day or month. */
    void counted() {
        if (pending().isPresent()) {
            worker.execute(this::tell);
        }
    }

    /**
     * Reads the totals again when that failed, and wakes what waited once a new period or a higher limit lets it go on.
     */
    @Scheduled(identity = "spend-limit", every = "60s", delayed = "60s", concurrentExecution = ConcurrentExecution.SKIP)
    void check() {
        if (limited() && !usage.spent().complete()) {
            load();
        }
        watch();
    }

    private void watch() {
        boolean wakes;
        synchronized (this) {
            boolean holds = holdsBackground();
            wakes = held && !holds;
            held = holds;
        }
        if (wakes) {
            reopened.accept(new AutonomyChanged(false));
        }
    }

    private void load() {
        try {
            usage.loadSpent();
        } catch (RuntimeException e) {
            Log.warnf("What was spent this month cannot be read (%s), so background work waits. It is tried again in a minute",
                    e.getClass().getSimpleName());
        }
    }

    private SpendLimits limits() {
        SpendLimits set = state.limits();
        return set != null ? set : new SpendLimits(config.perDay().orElse(null), config.perMonth().orElse(null));
    }

    private boolean limited() {
        return possible() && limits().any();
    }

    /** A state that cannot be read may have held a limit. It matters only where a limit can work. */
    private boolean unreadable() {
        return state.unreadable() && possible();
    }

    private boolean blocks() {
        return config.onLimit() == SpendLimitConfig.Action.BLOCK;
    }

    private Optional<String> chatRefusal() {
        return !blocks() ? Optional.empty()
                : reached(BigDecimal.ONE).map(use -> "I did not call the model, because the spending limit of "
                        + money(use.limit()) + " per " + use.period().label() + " is reached. " + restart(use.period())
                        + CONSOLE);
    }

    private Optional<String> backgroundRefusal() {
        if (!blocks()) {
            return Optional.empty();
        }
        if (unreadable() || (limited() && !usage.spent().complete())) {
            return Optional.of("I did not call the model, because I cannot read what was spent or what the limit is, and "
                    + "background work waits until I can.");
        }
        return reached(config.backgroundStopAt()).map(use -> "I did not call the model, because background work stops at "
                + percent(config.backgroundStopAt()) + "% of the spending limit of " + money(use.limit()) + " per "
                + use.period().label() + ". " + restart(use.period()) + CONSOLE);
    }

    /** The limit of which {@code part} is spent. When it is so for both, the month, because it starts again later. */
    private Optional<Use> reached(BigDecimal part) {
        if (!limited()) {
            return Optional.empty();
        }
        Spent spent = usage.spent();
        return Arrays.stream(SpendPeriod.values()).flatMap(period -> use(period, spent).stream())
                .filter(use -> use.reaches(part)).max(Comparator.comparing(Use::period));
    }

    private Optional<Use> use(SpendPeriod period, Spent spent) {
        BigDecimal limit = limits().of(period);
        return limit == null ? Optional.empty() : Optional.of(new Use(period, spent.of(period), limit));
    }

    private record Notice(Use use, SpendFile.Told told) {
    }

    private Optional<Notice> pending() {
        return reached(config.warnAt().min(BigDecimal.ONE)).isEmpty() ? Optional.empty()
                : Arrays.stream(SpendPeriod.values()).flatMap(period -> pending(period).stream())
                        .max(Comparator.comparing((Notice notice) -> notice.told().level())
                                .thenComparing(notice -> notice.use().period()));
    }

    private Optional<Notice> pending(SpendPeriod period) {
        LocalDate today = usage.today();
        return use(period, usage.spent()).filter(use -> use.reaches(config.warnAt())).map(use -> {
            SpendFile.Level level = use.reaches(BigDecimal.ONE) ? SpendFile.Level.LIMIT : SpendFile.Level.WARNING;
            return new Notice(use, new SpendFile.Told(period.idOf(today), level));
        }).filter(notice -> {
            SpendFile.Told last = state.told().get(period);
            return last == null || !last.covers(notice.told().period(), notice.told().level());
        });
    }

    private synchronized void tell() {
        for (Optional<Notice> next = pending(); next.isPresent(); next = pending()) {
            var chat = chats.mostRecent();
            if (chat.isEmpty()) {
                return;
            }
            Notice notice = next.get();
            state = state.with(notice.use().period(), notice.told());
            notices.accept(new MessageCardReadyEvent(MessageOrigin.SYSTEM_NOTICE, chat.get().providerId(),
                    chat.get().chatId(), card(notice), this::remember));
        }
    }

    /** Runs when a notice arrived. A notice that did not is sent again after a restart. */
    private synchronized void remember() {
        if (state.unreadable()) {
            return;
        }
        try {
            file.write(state);
        } catch (UncheckedIOException e) {
            Log.warnf("The owner may be told about the spending again after a restart: %s", e.getMessage());
        }
    }

    private MessageCard card(Notice notice) {
        Use use = notice.use();
        boolean atLimit = notice.told().level() == SpendFile.Level.LIMIT;
        String share = percentOf(use) + "% of the spending limit of this " + use.period().label() + " is spent";
        String effect;
        if (!blocks()) {
            effect = "Nothing stops, because qlawkus.cost.limit.on-limit is warn-only.";
        } else if (atLimit) {
            effect = "I make no more model calls, not even for your messages. " + restart(use.period());
        } else {
            effect = "Background work stops at " + percent(config.backgroundStopAt())
                    + "%, and my answers to you stop at 100%.";
        }
        return MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU, share)
                .line(new OwnedText("The model calls cost about " + money(use.spent()) + " of " + money(use.limit()) + "."))
                .line(new OwnedText(effect + CONSOLE)).build();
    }

    private SpendStatus.Period statusOf(SpendPeriod period, Spent spent) {
        Optional<Use> use = use(period, spent);
        return new SpendStatus.Period(spent.of(period), use.map(Use::limit).orElse(null),
                use.map(SpendGate::percentOf).orElse(null), resetsAt(period));
    }

    private double usedPart(SpendPeriod period) {
        return limited() ? use(period, usage.spent()).map(use -> use.spent().doubleValue() / use.limit().doubleValue())
                .orElse(Double.NaN) : Double.NaN;
    }

    private ZonedDateTime resetsAt(SpendPeriod period) {
        return period.resetsOn(usage.today()).atStartOfDay(usage.zone());
    }

    private String restart(SpendPeriod period) {
        return "It starts again on " + period.resetsOn(usage.today()) + " at midnight (" + usage.zone() + ").";
    }

    private String money(BigDecimal amount) {
        BigDecimal shown = amount.setScale(Math.max(2, Math.min(4, amount.stripTrailingZeros().scale())), RoundingMode.HALF_UP);
        return shown.toPlainString() + " " + prices.currency();
    }

    private static int percentOf(Use use) {
        return use.spent().movePointRight(2).divide(use.limit(), 0, RoundingMode.DOWN).intValue();
    }

    private static String percent(BigDecimal part) {
        return part.movePointRight(2).stripTrailingZeros().toPlainString();
    }

    /** Whether the owner entered a price above zero, so that calls can add up. */
    private boolean possible() {
        return prices.enabled() && (prices.inputPerMillion().signum() > 0 || prices.outputPerMillion().signum() > 0
                || prices.models().values().stream().anyMatch(price -> !free(price)));
    }

    private boolean free(String model) {
        CostConfig.ModelPrice price = model == null ? null : prices.models().get(model);
        return price != null && free(price);
    }

    private static boolean free(CostConfig.ModelPrice price) {
        return price.inputPerMillion().signum() == 0 && price.outputPerMillion().signum() == 0
                && price.cachedInputPerMillion().orElse(BigDecimal.ZERO).signum() == 0
                && price.cacheWriteInputPerMillion().orElse(BigDecimal.ZERO).signum() == 0;
    }

    private static void requirePart(String name, BigDecimal part) {
        if (part.signum() <= 0 || part.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalStateException("qlawkus.cost.limit." + name + " must be above 0 and at most 1");
        }
    }
}
