package de.nimmerland.guardian.mc;

import de.nimmerland.guardian.Guardian;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.server.timings.ObjectTimings;
import net.neoforged.neoforge.server.timings.TimeTracker;

/**
 * On-demand block-entity timing using NeoForge's built-in TimeTracker (the engine behind
 * /neoforge tracking). Costs nothing while idle; only runs for a few seconds when asked.
 */
public final class BeProfiler {
    public record Entry(ResourceKey<Level> level, BlockPos pos, String blockId, String beType, double microsPerTick) {
        public ChunkKey chunk() { return new ChunkKey(level, net.minecraft.world.level.ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4)); }
    }
    public record Result(long takenAtMs, int seconds, boolean automatic, List<Entry> entries) {}

    private int ticksLeft = -1;
    private int seconds;
    private boolean automatic;
    private Consumer<Result> callback;
    private Result last;

    public boolean running() { return ticksLeft >= 0; }
    public Result last() { return last; }

    /** Returns false if a profile is already running. */
    public boolean start(int seconds, boolean automatic, Consumer<Result> callback) {
        if (running()) return false;
        this.seconds = Math.max(6, Math.min(60, seconds)); // >= 6 s so each ticking BE fills its 100-sample window
        this.automatic = automatic;
        this.callback = callback;
        TimeTracker.BLOCK_ENTITY_UPDATE.reset();
        TimeTracker.BLOCK_ENTITY_UPDATE.enable(this.seconds + 2);
        ticksLeft = this.seconds * 20;
        return true;
    }

    /** Called every tick. */
    public void tick() {
        if (ticksLeft < 0) return;
        if (ticksLeft-- > 0) return;
        List<Entry> out = new ArrayList<>();
        for (ObjectTimings<BlockEntity> t : TimeTracker.BLOCK_ENTITY_UPDATE.getTimingData()) {
            WeakReference<BlockEntity> ref = t.getObject();
            BlockEntity be = ref == null ? null : ref.get();
            if (be == null || be.isRemoved() || be.getLevel() == null) continue;
            double micros = t.getAverageTimings() / 1000.0;
            if (micros < 20) continue; // ignore noise; keeps the result small
            out.add(new Entry(be.getLevel().dimension(), be.getBlockPos().immutable(),
                    BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).toString(),
                    String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType())), micros));
        }
        TimeTracker.BLOCK_ENTITY_UPDATE.reset();
        out.sort((a, b) -> Double.compare(b.microsPerTick(), a.microsPerTick()));
        last = new Result(System.currentTimeMillis(), seconds, automatic, out.size() > 500 ? List.copyOf(out.subList(0, 500)) : List.copyOf(out));
        ticksLeft = -1;
        Consumer<Result> cb = callback;
        callback = null;
        if (cb != null) {
            try { cb.accept(last); } catch (RuntimeException e) { Guardian.LOG.warn("[Guardian] profile callback failed: {}", e.toString()); }
        }
    }
}
