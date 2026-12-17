package de.nimmerland.guardian.core;

public enum HealthState {
    HEALTHY, ELEVATED, STRESSED, CRITICAL;

    public boolean atLeast(HealthState other) { return ordinal() >= other.ordinal(); }
}
