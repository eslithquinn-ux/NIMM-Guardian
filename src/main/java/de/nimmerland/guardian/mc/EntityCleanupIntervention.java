package de.nimmerland.guardian.mc;

import de.nimmerland.guardian.Guardian;
import de.nimmerland.guardian.GuardianConfig;
import de.nimmerland.guardian.core.Intervention;

/** Requests a cleanup pass over hotspot chunks on the next scan. Removals cannot be undone, so they are narrow. */
public final class EntityCleanupIntervention implements Intervention {
    @Override public String id() { return "entity-cleanup"; }
    @Override public String describe() {
        Snapshot s = Guardian.get().lastSnapshot();
        return "remove eligible old items, xp orbs and unowned non-persistent mobs in hotspot chunks"
                + (s == null ? "" : " (" + s.cleanupEligible + " eligible at last scan)");
    }
    @Override public boolean apply() {
        if (!GuardianConfig.CLEANUP_ENABLED.get()) return false;
        Guardian.get().scanner().requestCleanup();
        return true;
    }
    @Override public void restore() { /* nothing to restore */ }
}
