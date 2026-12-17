package de.nimmerland.guardian.core;

/** A temporary, reversible change. apply/restore are only called when not in dry-run. */
public interface Intervention {
    String id();
    String describe();
    /** Returns false if it could not be applied (nothing changed). */
    boolean apply();
    void restore();
}
