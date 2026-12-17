package de.nimmerland.guardian.mc;

import de.nimmerland.guardian.Guardian;
import de.nimmerland.guardian.GuardianConfig;
import de.nimmerland.guardian.core.EntityFacts;
import de.nimmerland.guardian.core.ProtectionRules;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

/**
 * Budgeted world scan over loaded chunks only. Work is split across ticks: each tick spends at most
 * scanBudgetMicros. Phases per level: count entities, count block-entity tickers, then (optional)
 * cleanup over hotspot chunks, then pastures.
 */
public final class WorldScanner {
    private enum Phase { IDLE, ENTITIES, TICKERS, CLEANUP, PASTURES, DONE }

    private final MinecraftServer server;
    private final Map<EntityType<?>, String> typeIds = new IdentityHashMap<>();
    private final List<ServerLevel> levels = new ArrayList<>();
    private Phase phase = Phase.IDLE;
    private int levelIdx, idx;
    private List<Entity> entities = List.of();
    private List<TickingBlockEntity> tickers = List.of();
    private final List<BlockPos> pastures = new ArrayList<>();
    private List<double[]> playerPos = List.of();
    private Set<Long> hotspots = Set.of();
    private Map<Long, int[]> piles = Map.of();
    private Map<Long, Set<String>> pileOwners = Map.of();
    private Snapshot building;
    private boolean cleanupRequested, cleanupThisScan;
    private int entityBudgetLeft;
    private long started;
    private int errors;

    public WorldScanner(MinecraftServer server) { this.server = server; }

    public boolean running() { return phase != Phase.IDLE; }
    public void requestCleanup() { cleanupRequested = true; }

    public void start() {
        if (running()) return;
        levels.clear();
        server.getAllLevels().forEach(levels::add);
        building = new Snapshot();
        cleanupThisScan = cleanupRequested;
        cleanupRequested = false;
        entityBudgetLeft = GuardianConfig.MAX_ENTITIES_PER_SCAN.get();
        levelIdx = 0;
        started = System.nanoTime();
        beginLevel();
    }

    private void beginLevel() {
        if (levelIdx >= levels.size()) { finish(); return; }
        ServerLevel level = levels.get(levelIdx);
        Snapshot.LevelStats ls = new Snapshot.LevelStats();
        ls.forcedChunks = level.getForcedChunks().size();
        ls.loadedChunks = level.getChunkSource().getLoadedChunksCount();
        building.levels.put(level.dimension().location().toString(), ls);
        List<Entity> list = new ArrayList<>();
        for (Entity e : level.getAllEntities()) list.add(e);
        entities = list;
        tickers = new ArrayList<>(level.blockEntityTickers);
        List<double[]> pp = new ArrayList<>();
        for (ServerPlayer p : level.players()) if (!p.isSpectator()) pp.add(new double[]{p.getX(), p.getY(), p.getZ()});
        playerPos = pp;
        pastures.clear();
        idx = 0;
        phase = Phase.ENTITIES;
    }

    /** Run up to the budget. Called every tick while running. */
    public void step() {
        if (!running()) return;
        long deadline = System.nanoTime() + GuardianConfig.SCAN_BUDGET_MICROS.get() * 1000L;
        int n = 0;
        while (running()) {
            if ((++n & 31) == 0 && System.nanoTime() > deadline) return;
            try {
            switch (phase) {
                case ENTITIES -> stepEntity();
                case TICKERS -> stepTicker();
                case CLEANUP -> stepCleanup();
                case PASTURES -> { stepPastures(); }
                case DONE -> { levelIdx++; beginLevel(); }
                default -> { return; }
            }
            } catch (RuntimeException ex) {
                // One bad entity/block entity must never stop the scan, let alone the server.
                if (errors++ < 5) Guardian.LOG.warn("[Guardian] Skipped an object during scan ({}): {}", phase, ex.toString());
            }
        }
    }

    private ServerLevel level() { return levels.get(levelIdx); }
    private String levelName() { return level().dimension().location().toString(); }

    private Snapshot.ChunkStat chunk(long pos) {
        return building.chunks.computeIfAbsent(new ChunkKey(level().dimension(), pos), k -> new Snapshot.ChunkStat());
    }

    private String typeId(EntityType<?> t) { return typeIds.computeIfAbsent(t, k -> BuiltInRegistries.ENTITY_TYPE.getKey(k).toString()); }

    private void stepEntity() {
        if (idx >= entities.size() || entityBudgetLeft <= 0) {
            if (entityBudgetLeft <= 0) building.truncated = true;
            idx = 0; phase = Phase.TICKERS; return;
        }
        Entity e = entities.get(idx++);
        entityBudgetLeft--;
        if (e == null || e.isRemoved()) return;
        building.levels.get(levelName()).entities++;
        building.entityTypes.merge(typeId(e.getType()), 1, Integer::sum);
        Snapshot.ChunkStat cs = chunk(e.chunkPosition().toLong());
        cs.entities++;
        if (e instanceof ItemEntity) cs.items++;
        CobblemonHook hook = Guardian.get().cobblemon();
        if (hook != null && hook.isPokemon(e)) {
            try { hook.observePokemon(e, System.currentTimeMillis()); } catch (RuntimeException ex) { Guardian.LOG.debug("[Guardian] observe failed: {}", ex.toString()); }
        }
    }

    private void stepTicker() {
        if (idx >= tickers.size()) {
            idx = 0;
            computeHotspots();
            phase = Phase.CLEANUP;
            return;
        }
        TickingBlockEntity t = tickers.get(idx++);
        BlockPos pos;
        String type;
        try { pos = t == null ? null : t.getPos(); type = t == null ? null : t.getType(); }
        catch (RuntimeException ex) { return; } // some mods' tickers misbehave; skip them
        if (pos == null) return;
        Snapshot.LevelStats ls = building.levels.get(levelName());
        ls.tickers++;
        Snapshot.ChunkStat cs = chunk(net.minecraft.world.level.ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        cs.tickers++;
        if ("minecraft:hopper".equals(type)) { ls.hoppers++; cs.hoppers++; }
        else if ("cobblemon:pasture".equals(type)) { ls.pastures++; if (pastures.size() < 2000) pastures.add(pos.immutable()); }
    }

    private void computeHotspots() {
        int threshold = GuardianConfig.CHUNK_ENTITY_HOTSPOT.get();
        Set<Long> hs = new HashSet<>();
        building.chunks.forEach((k, v) -> { if (k.level() == level().dimension() && v.entities >= threshold) hs.add(k.pos()); });
        hotspots = hs;
        int pile = GuardianConfig.PILE_ITEMS_PER_CHUNK.get();
        Map<Long, int[]> ps = new java.util.HashMap<>();
        if (pile > 0) building.chunks.forEach((k, v) -> { if (k.level() == level().dimension() && v.items >= pile) ps.put(k.pos(), new int[1]); });
        piles = ps;
        pileOwners = new java.util.HashMap<>();
    }

    /** Item piles: trim to itemPileKeep regardless of item age (items in non-ticking chunks never age). */
    private void pileItem(Entity e, long chunkPos) {
        int[] seen = piles.get(chunkPos);
        if (++seen[0] <= GuardianConfig.PILE_KEEP_ITEMS.get() || e.hasCustomName()) return;
        building.pileEligible++;
        if (!Guardian.get().dryRun() && building.cleanupRemoved + building.pileRemoved < GuardianConfig.MAX_REMOVALS_PER_RUN.get()) { e.discard(); building.pileRemoved++; }
    }

    private void finishPiles() {
        for (Map.Entry<Long, int[]> p : piles.entrySet()) {
            ChunkKey key = new ChunkKey(level().dimension(), p.getKey());
            Set<String> owners = pileOwners.getOrDefault(p.getKey(), Set.of());
            String text = key.describe() + ": " + building.chunks.get(key).items + " items"
                    + (building.levels.get(levelName()).forcedChunks > 0 && level().getForcedChunks().contains(p.getKey().longValue()) ? " [force-loaded]" : "")
                    + (owners.isEmpty() ? "" : ", owned Pokémon here: " + String.join(", ", owners));
            building.piles.add(text);
            building.pileKeys.add(key);
        }
        piles = Map.of();
    }

    private void stepCleanup() {
        if ((hotspots.isEmpty() && piles.isEmpty()) || idx >= entities.size()) { idx = 0; finishPiles(); phase = Phase.PASTURES; return; }
        Entity e = entities.get(idx++);
        if (e == null || e.isRemoved() || e instanceof Player) return;
        long cp = e.chunkPosition().toLong();
        if (piles.containsKey(cp)) {
            if (e instanceof ItemEntity) { pileItem(e, cp); return; }
            CobblemonHook hook = Guardian.get().cobblemon();
            String owned = hook == null ? null : hook.describeOwned(e);
            if (owned != null) { Set<String> s = pileOwners.computeIfAbsent(cp, k -> new java.util.TreeSet<>()); if (s.size() < 8) s.add(owned); }
        }
        if (!hotspots.contains(cp)) return;
        EntityFacts f = facts(e);
        if (!Guardian.get().protectionRules().removable(f)) return;
        building.cleanupEligible++;
        boolean act = cleanupThisScan && !Guardian.get().dryRun() && building.cleanupRemoved < GuardianConfig.MAX_REMOVALS_PER_RUN.get();
        if (act) { e.discard(); building.cleanupRemoved++; }
    }

    private void stepPastures() {
        CobblemonHook hook = Guardian.get().cobblemon();
        if (hook != null && GuardianConfig.PASTURE_ENABLED.get() && !pastures.isEmpty()) {
            try { hook.processPastures(level(), List.copyOf(pastures), System.currentTimeMillis()); }
            catch (RuntimeException ex) { Guardian.LOG.warn("[Guardian] Pasture scan failed in {}: {}", levelName(), ex.toString()); }
        }
        pastures.clear();
        phase = Phase.DONE;
    }

    private void finish() {
        building.scanNanos = System.nanoTime() - started;
        entities = List.of(); tickers = List.of(); levels.clear(); hotspots = Set.of();
        Snapshot s = building;
        building = null;
        phase = Phase.IDLE;
        Guardian.get().onScanComplete(s, cleanupThisScan);
    }

    private EntityFacts facts(Entity e) {
        CobblemonHook hook = Guardian.get().cobblemon();
        boolean isPokemon = hook != null && hook.isPokemon(e);
        boolean[] pf = isPokemon ? hook.pokemonFlags(e) : new boolean[3];
        EntityFacts.Kind kind = isPokemon ? EntityFacts.Kind.POKEMON
                : e instanceof ItemEntity ? EntityFacts.Kind.ITEM
                : e instanceof ExperienceOrb ? EntityFacts.Kind.XP_ORB
                : e instanceof Mob ? EntityFacts.Kind.MOB : EntityFacts.Kind.OTHER;
        int age = e instanceof ItemEntity it ? it.getAge() : e.tickCount;
        return new EntityFacts(kind, typeId(e.getType()), age, e.hasCustomName(),
                e instanceof OwnableEntity o && o.getOwnerUUID() != null,
                e instanceof Leashable l && l.isLeashed(),
                e instanceof Mob m && m.isPersistenceRequired(),
                e.isVehicle() || e.isPassenger(),
                isPokemon, pf[0], pf[1], pf[2], nearPlayer(e));
    }

    private boolean nearPlayer(Entity e) {
        double r = GuardianConfig.PLAYER_SAFE_RADIUS.get();
        double r2 = r * r;
        for (double[] p : playerPos) {
            double dx = p[0] - e.getX(), dy = p[1] - e.getY(), dz = p[2] - e.getZ();
            if (dx * dx + dy * dy + dz * dz <= r2) return true;
        }
        return false;
    }

    public static ProtectionRules buildRules() {
        return new ProtectionRules(Set.copyOf(GuardianConfig.PROTECTED_TYPES.get()), Set.copyOf(GuardianConfig.CLEANABLE_MOBS.get()),
                GuardianConfig.ITEM_MIN_AGE_S.get() * 20, GuardianConfig.CLEAN_XP.get(), GuardianConfig.CLEAN_WILD_POKEMON.get());
    }
}
