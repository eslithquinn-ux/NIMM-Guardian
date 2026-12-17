package de.nimmerland.guardian.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Applies reversible interventions one at a time while the server is stressed, checks whether
 * each helped after a verification delay, and restores them all once the server stays healthy.
 * Pure logic: time and MSPT are passed in, so it can be unit-tested.
 */
public final class InterventionController {
    public record Active(Intervention intervention, long appliedAtMs, double baselineMspt, boolean simulated) {}

    private final List<Intervention> ladder;
    private final long verifyDelayMs;
    private final long restoreAfterHealthyMs;
    private final Consumer<String> history;
    private final Map<String, Active> active = new LinkedHashMap<>();
    private long healthySinceMs = -1;
    private long lastStepMs = Long.MIN_VALUE / 2;

    public InterventionController(List<Intervention> ladder, long verifyDelayMs, long restoreAfterHealthyMs, Consumer<String> history) {
        this.ladder = List.copyOf(ladder);
        this.verifyDelayMs = verifyDelayMs;
        this.restoreAfterHealthyMs = restoreAfterHealthyMs;
        this.history = history;
    }

    /** Called about once per second. {@code force} = manual /guardian stabilize. */
    public void update(HealthState state, double mspt, long nowMs, boolean dryRun, boolean force) {
        if (state.atLeast(HealthState.STRESSED) || force) {
            healthySinceMs = -1;
            if (force || nowMs - lastStepMs >= verifyDelayMs) {
                verifyLast(mspt);
                applyNext(mspt, nowMs, dryRun);
                lastStepMs = nowMs;
            }
        } else if (state == HealthState.HEALTHY && !active.isEmpty()) {
            if (healthySinceMs < 0) healthySinceMs = nowMs;
            if (nowMs - healthySinceMs >= restoreAfterHealthyMs) restoreAll("server healthy for " + (restoreAfterHealthyMs / 1000) + "s");
        } else {
            healthySinceMs = -1;
        }
    }

    private void verifyLast(double mspt) {
        Active last = null;
        for (Active a : active.values()) last = a;
        if (last == null) return;
        double delta = last.baselineMspt() - mspt;
        history.accept(String.format("verify %s: MSPT %.1f -> %.1f (%s)%s", last.intervention().id(), last.baselineMspt(), mspt,
                delta > 1 ? "helped" : "no clear effect", last.simulated() ? " [dry-run]" : ""));
    }

    private void applyNext(double mspt, long nowMs, boolean dryRun) {
        for (Intervention i : ladder) {
            if (active.containsKey(i.id())) continue;
            boolean ok = dryRun || i.apply();
            if (!ok) continue;
            active.put(i.id(), new Active(i, nowMs, mspt, dryRun));
            history.accept((dryRun ? "[dry-run] would apply " : "applied ") + i.id() + ": " + i.describe());
            return;
        }
    }

    public void restoreAll(String reason) {
        if (active.isEmpty()) return;
        List<Active> list = new ArrayList<>(active.values());
        for (int k = list.size() - 1; k >= 0; k--) {
            Active a = list.get(k);
            if (!a.simulated()) {
                try { a.intervention().restore(); } catch (RuntimeException e) { history.accept("restore failed for " + a.intervention().id() + ": " + e); }
            }
            history.accept((a.simulated() ? "[dry-run] would restore " : "restored ") + a.intervention().id() + " (" + reason + ")");
        }
        active.clear();
        healthySinceMs = -1;
    }

    public List<Active> active() { return List.copyOf(active.values()); }
}
