package de.nimmerland.guardian.mc;

import de.nimmerland.guardian.GuardianConfig;
import de.nimmerland.guardian.core.Intervention;
import net.minecraft.server.MinecraftServer;

/** Lowers simulation distance (not view distance: players still see the world). Restored on recovery. */
public final class SimulationDistanceIntervention implements Intervention {
    private static int original = -1;
    private final MinecraftServer server;
    private final boolean toMinimum;

    public SimulationDistanceIntervention(MinecraftServer server, boolean toMinimum) { this.server = server; this.toMinimum = toMinimum; }

    @Override public String id() { return toMinimum ? "sim-distance-min" : "sim-distance-step"; }
    @Override public String describe() {
        return toMinimum ? "lower simulation distance to " + GuardianConfig.MIN_SIM_DISTANCE.get() : "lower simulation distance by 2";
    }

    @Override public boolean apply() {
        if (!GuardianConfig.ALLOW_SIM_DISTANCE.get()) return false;
        int cur = server.getPlayerList().getSimulationDistance();
        int min = GuardianConfig.MIN_SIM_DISTANCE.get();
        int target = toMinimum ? min : Math.max(min, cur - 2);
        if (target >= cur) return false;
        if (original < 0) original = cur;
        server.getPlayerList().setSimulationDistance(target);
        return true;
    }

    @Override public void restore() {
        if (original > 0) server.getPlayerList().setSimulationDistance(original);
        original = -1;
    }
}
