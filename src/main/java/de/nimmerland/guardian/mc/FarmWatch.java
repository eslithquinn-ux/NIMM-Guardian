package de.nimmerland.guardian.mc;

import de.nimmerland.guardian.Guardian;
import de.nimmerland.guardian.GuardianConfig;
import de.nimmerland.guardian.core.Cooldowns;
import de.nimmerland.guardian.core.WindowCounter;
import de.nimmerland.guardian.integration.ClaimLookup;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ChunkPos;

/**
 * Event-driven mob farm detection: counts hostile deaths per chunk in a time window. A chunk over
 * the threshold is a farm. Owner = claim owner if a claim mod answers, else the nearest player.
 * Guardian only warns and reports; it never touches blocks.
 */
public final class FarmWatch {
    private WindowCounter<ChunkKey> deaths = newCounter();
    private final Cooldowns cooldowns = new Cooldowns();
    private final ClaimLookup claims;

    public FarmWatch(ClaimLookup claims) { this.claims = claims; }

    private static WindowCounter<ChunkKey> newCounter() { return new WindowCounter<>(GuardianConfig.FARM_WINDOW_S.get() * 1000L, 20_000); }
    public void reload() { deaths = newCounter(); }

    public void onDeath(LivingEntity e) {
        if (!(e instanceof Enemy) || !(e.level() instanceof ServerLevel level)) return;
        long now = System.currentTimeMillis();
        ChunkKey key = new ChunkKey(level.dimension(), e.chunkPosition().toLong());
        deaths.add(key, now);
        int count = deaths.count(key, now);
        if (count < GuardianConfig.FARM_DEATHS_PER_WINDOW.get()) return;
        flag(level, key, e.blockPosition(), count, now);
    }

    private void flag(ServerLevel level, ChunkKey key, BlockPos pos, int count, long now) {
        Guardian g = Guardian.get();
        ChunkPos cp = new ChunkPos(key.pos());
        String area = level.dimension().location() + ":" + (cp.x >> 2) + "," + (cp.z >> 2); // 4x4 chunk region
        if (!cooldowns.tryAcquire(area, now, GuardianConfig.FARM_WARN_COOLDOWN_H.get() * 3_600_000L)) return;

        Optional<UUID> owner = claims.ownerAt(level, pos);
        String how = "claim";
        if (owner.isEmpty()) {
            ServerPlayer nearest = null; double best = 48 * 48;
            for (ServerPlayer p : level.players()) {
                double d = p.distanceToSqr(pos.getX(), pos.getY(), pos.getZ());
                if (d < best) { best = d; nearest = p; }
            }
            owner = Optional.ofNullable(nearest).map(ServerPlayer::getUUID);
            how = "nearest player";
        }
        String posText = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        String who = owner.map(u -> { ServerPlayer p = g.server().getPlayerList().getPlayer(u); return p != null ? p.getGameProfile().getName() : u.toString(); }).orElse("unknown");
        g.history("mob farm suspected at " + key.describe() + ": " + count + " hostile deaths/window, owner " + who + " (" + how + ")");
        if (owner.isPresent() && !g.isExempt(owner.get(), who)) {
            g.messenger().tell(owner.get(), GuardianConfig.FARM_WARNING.get().replace("%pos%", posText));
            int n = g.state().incFarmWarnings(area + "|" + owner.get());
            if (n >= GuardianConfig.FARM_REPORT_AFTER.get())
                g.messenger().staff("repeated mob farm by " + who + " near " + posText + " in " + level.dimension().location() + " (" + n + " warnings)");
        }
    }

    public Map<ChunkKey, Integer> lastWindow() { return deaths.lastWindow(System.currentTimeMillis()); }
}
