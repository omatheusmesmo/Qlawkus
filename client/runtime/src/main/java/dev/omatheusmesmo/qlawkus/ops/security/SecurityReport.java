package dev.omatheusmesmo.qlawkus.ops.security;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;

/** The risky settings this instance runs with, for the startup report, the console and the admin API. */
@ApplicationScoped
public class SecurityReport {

    static final int LONGEST_REASON = 500;

    private final Iterable<SecurityChecks> modules;
    private final SecurityAcknowledgements acknowledgements;

    @Inject
    SecurityReport(Instance<SecurityChecks> modules, SecurityAcknowledgements acknowledgements) {
        this((Iterable<SecurityChecks>) modules, acknowledgements);
    }

    SecurityReport(Iterable<SecurityChecks> modules, SecurityAcknowledgements acknowledgements) {
        this.modules = modules;
        this.acknowledgements = acknowledgements;
    }

    /** The highest level first. */
    public List<SecurityFinding> findings() {
        return checks().stream().flatMap(check -> finding(check).stream())
                .sorted(Comparator.comparing(SecurityFinding::level).thenComparing(SecurityFinding::id)).toList();
    }

    /**
     * Records that the owner runs with this on purpose.
     *
     * @throws NoSuchElementException when no module of this build has the check
     * @throws IllegalStateException when its setting is not risky now, so there is nothing to accept
     * @throws IllegalArgumentException when the reason is missing or too long
     */
    public SecurityFinding acknowledge(String id, String reason, String by) {
        SecurityCheck check = check(id);
        if (reason == null || reason.isBlank() || reason.length() > LONGEST_REASON) {
            throw new IllegalArgumentException("Give a reason of up to " + LONGEST_REASON + " characters");
        }
        SecurityFinding finding = finding(check)
                .orElseThrow(() -> new IllegalStateException(id + " is not a finding now"));
        acknowledgements.put(id, new SecurityAcknowledgement(finding.state(), reason.strip(), by, Instant.now()));
        Log.infof("Security finding acknowledged check=%s by=%s", id, by);
        return finding(check).orElse(finding);
    }

    /** Takes the acknowledgement back, so the finding warns again. False when there was none. */
    public boolean withdraw(String id, String by) {
        check(id);
        boolean removed = acknowledgements.remove(id);
        if (removed) {
            Log.infof("Security acknowledgement withdrawn check=%s by=%s", id, by);
        }
        return removed;
    }

    /** Every check of the modules in this build, risky now or not. */
    public List<SecurityCheck> checks() {
        List<SecurityCheck> all = new ArrayList<>();
        modules.forEach(module -> all.addAll(module.checks()));
        return all;
    }

    private SecurityCheck check(String id) {
        return checks().stream().filter(check -> check.id().equals(id)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("There is no check named " + id));
    }

    private Optional<SecurityFinding> finding(SecurityCheck check) {
        return state(check).map(state -> SecurityFinding.of(check, state, acknowledgements.of(check.id())));
    }

    /** A setting that cannot be read is a finding: nobody can say that it is safe. */
    private static Optional<String> state(SecurityCheck check) {
        try {
            return check.finding().get();
        } catch (RuntimeException e) {
            return Optional.of("unknown (%s)".formatted(e.getClass().getSimpleName()));
        }
    }
}
