package de.nimmerland.guardian.core;

/**
 * Classifies MSPT with hysteresis: escalation needs {@code escalateSamples} consecutive samples
 * at a worse level, recovery needs {@code recoverSamples} consecutive samples at a better level.
 */
public final class HealthEvaluator {
    private final double elevatedMspt, stressedMspt, criticalMspt;
    private final int escalateSamples, recoverSamples;
    private HealthState state = HealthState.HEALTHY;
    private HealthState pending = HealthState.HEALTHY;
    private int pendingCount;

    public HealthEvaluator(double elevatedMspt, double stressedMspt, double criticalMspt, int escalateSamples, int recoverSamples) {
        this.elevatedMspt = elevatedMspt;
        this.stressedMspt = stressedMspt;
        this.criticalMspt = criticalMspt;
        this.escalateSamples = Math.max(1, escalateSamples);
        this.recoverSamples = Math.max(1, recoverSamples);
    }

    public HealthState classify(double mspt) {
        if (mspt >= criticalMspt) return HealthState.CRITICAL;
        if (mspt >= stressedMspt) return HealthState.STRESSED;
        if (mspt >= elevatedMspt) return HealthState.ELEVATED;
        return HealthState.HEALTHY;
    }

    /** Feed one sample (typically the mean MSPT over the last second). Returns the current state. */
    public HealthState sample(double mspt) {
        HealthState raw = classify(mspt);
        if (raw == state) { pendingCount = 0; pending = state; return state; }
        if (raw != pending) { pending = raw; pendingCount = 0; }
        pendingCount++;
        int needed = raw.ordinal() > state.ordinal() ? escalateSamples : recoverSamples;
        if (pendingCount >= needed) { state = raw; pendingCount = 0; }
        return state;
    }

    public HealthState state() { return state; }
}
