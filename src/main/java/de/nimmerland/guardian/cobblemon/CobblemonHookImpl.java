package de.nimmerland.guardian.cobblemon;

import com.cobblemon.mod.common.Cobblemon;
import com.cobblemon.mod.common.api.storage.StoreCoordinates;
import com.cobblemon.mod.common.api.storage.pc.PCStore;
import com.cobblemon.mod.common.block.entity.PokemonPastureBlockEntity;
import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import com.cobblemon.mod.common.pokemon.Pokemon;
import de.nimmerland.guardian.Guardian;
import de.nimmerland.guardian.GuardianConfig;
import de.nimmerland.guardian.core.PastureClassifier;
import de.nimmerland.guardian.core.PastureRules;
import de.nimmerland.guardian.mc.PastureInfo;
import de.nimmerland.guardian.mc.CobblemonHook;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Cobblemon integration. Recall uses PokemonPastureBlockEntity.releasePokemon(UUID), the same call
 * Cobblemon's own "unpasture" button makes. A pastured Pokémon stays in its PC slot the whole time,
 * so releasing the tether never moves, copies or deletes it; we still verify the slot before/after.
 */
public final class CobblemonHookImpl implements CobblemonHook {
    private record Tether(ServerLevel level, BlockPos pasture, PokemonPastureBlockEntity.Tethering t) {}

    private final Map<UUID, List<Tether>> round = new HashMap<>();
    private static final class LeftOut { UUID owner; long firstFarMs, warnedMs; ServerLevel level; String species; String pos; }
    private final Map<UUID, LeftOut> leftOut = new HashMap<>();
    private final Set<UUID> seenFar = new HashSet<>();
    private Map<UUID, Integer> virtualCounts = new HashMap<>();
    private Map<UUID, Integer> lastVirtual = Map.of();
    private final List<PastureInfo> roundPastures = new ArrayList<>();
    private List<PastureInfo> lastPastures = List.of();
    private final de.nimmerland.guardian.core.Cooldowns farmCooldown = new de.nimmerland.guardian.core.Cooldowns();
    private final de.nimmerland.guardian.core.Cooldowns reportCooldown = new de.nimmerland.guardian.core.Cooldowns();
    private Map<UUID, Integer> counts = Map.of();
    private final Map<UUID, String> names = new HashMap<>();

    @Override public boolean isPokemon(Entity e) { return e instanceof PokemonEntity; }

    @Override public boolean[] pokemonFlags(Entity e) {
        PokemonEntity pe = (PokemonEntity) e;
        Pokemon p = pe.getPokemon();
        boolean owned = pe.getOwnerUUID() != null || p.getOwnerUUID() != null || pe.getTethering() != null || !p.isWild();
        boolean rare = p.getShiny() || p.isLegendary() || p.isMythical() || p.isUltraBeast() || pe.isUncatchable();
        boolean busy = pe.isBusy() || pe.isBattling() || pe.isBattleClone() || pe.isVehicle() || pe.isPassenger();
        return new boolean[]{owned, rare, busy};
    }

    @Override public void processPastures(ServerLevel level, List<BlockPos> pastures, long nowMs) {
        for (BlockPos pos : pastures) {
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof PokemonPastureBlockEntity pasture)) continue;
            boolean virtual = "virtualloot:virtual_pasture".equals(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString());
            if (roundPastures.size() < 2000) roundPastures.add(describePasture(level, pos, pasture, virtual));
            if (virtual) {
                for (PokemonPastureBlockEntity.Tethering t : pasture.getTetheredPokemon()) if (t.getPlayerId() != null) virtualCounts.merge(t.getPlayerId(), 1, Integer::sum);
                if (!GuardianConfig.PASTURE_COUNT_VIRTUAL.get()) continue;
            }
            for (PokemonPastureBlockEntity.Tethering t : List.copyOf(pasture.getTetheredPokemon())) {
                if (t.getPlayerId() == null) continue;
                round.computeIfAbsent(t.getPlayerId(), k -> new ArrayList<>()).add(new Tether(level, pos, t));
                if (t.getPlayerName() != null) { names.put(t.getPlayerId(), t.getPlayerName()); Guardian.get().state().rememberName(t.getPlayerId(), t.getPlayerName()); }
            }
        }
    }

    @Override public void finishPastureRound(long nowMs) {
        Guardian g = Guardian.get();
        Map<UUID, Integer> newCounts = new HashMap<>();
        int limit = GuardianConfig.PASTURE_MAX_PER_PLAYER.get();
        long offlineMs = GuardianConfig.PASTURE_OWNER_OFFLINE_DAYS.get() * 86_400_000L;
        long graceMs = GuardianConfig.PASTURE_GRACE_MIN.get() * 60_000L;
        boolean mayRecall = GuardianConfig.PASTURE_RECALL_ENABLED.get() && !g.dryRun();

        for (Map.Entry<UUID, List<Tether>> e : round.entrySet()) {
            UUID owner = e.getKey();
            List<Tether> list = e.getValue();
            newCounts.put(owner, list.size());
            if (g.isExempt(owner, names.get(owner))) { g.state().clearPastureWarning(owner); continue; }

            boolean online = g.server().getPlayerList().getPlayer(owner) != null;
            long lastSeen = g.state().lastSeen(owner, nowMs);
            boolean inactive = !online && nowMs - lastSeen > offlineMs;
            int excess = list.size() - limit;
            if (!inactive && excess <= 0) { g.state().clearPastureWarning(owner); continue; }

            // Which tethers violate: all if inactive owner, otherwise the excess (stable order by Pokémon id).
            List<Tether> violating = new ArrayList<>(list);
            if (!inactive) {
                violating.sort(Comparator.comparing(x -> x.t().getPokemonId().toString()));
                violating = violating.subList(0, excess);
            }
            long warnedAt = g.state().pastureWarnedAt(owner);
            if (warnedAt <= 0) {
                String msg = GuardianConfig.PASTURE_WARNING.get().replace("%count%", String.valueOf(list.size()))
                        .replace("%limit%", String.valueOf(limit)).replace("%grace%", String.valueOf(GuardianConfig.PASTURE_GRACE_MIN.get()));
                g.messenger().tell(owner, msg);
                g.state().setPastureWarnedAt(owner, nowMs);
                g.history("pasture warning -> " + g.nameOf(owner) + " (" + list.size() + " pastured" + (inactive ? ", owner inactive" : "") + ")");
                continue;
            }
            int recalled = 0, skipped = 0;
            for (Tether v : violating) {
                PastureRules.Decision d = PastureRules.decide(facts(v, owner, warnedAt, nowMs, graceMs));
                if (d.action() == PastureRules.Action.SKIP) { skipped++; g.debug("pasture skip " + v.t().getPokemonId() + ": " + d.reason()); continue; }
                if (d.action() != PastureRules.Action.RECALL) continue;
                if (!mayRecall) { g.history("[warn-only] would recall " + v.t().getPokemonId() + " of " + g.nameOf(owner)); continue; }
                if (recall(v)) recalled++; else skipped++;
            }
            if (recalled > 0 || skipped > 0)
                g.history("pasture round " + g.nameOf(owner) + ": recalled " + recalled + ", skipped " + skipped);
            if (recalled > 0) g.messenger().tell(owner, "Nimmerland Guardian returned " + recalled + " pastured Pokémon to your PC (same slots).");
        }
        // Owners with no pastured Pokémon left in loaded chunks keep their warning until seen again; clear stale ones.
        Set<UUID> gone = new HashSet<>(counts.keySet());
        gone.removeAll(newCounts.keySet());
        for (UUID u : gone) g.state().clearPastureWarning(u);
        lastPastures = List.copyOf(roundPastures);
        roundPastures.clear();
        enforceBreedingOnly(nowMs);
        counts = newCounts;
        lastVirtual = virtualCounts;
        virtualCounts = new HashMap<>();
        round.clear();
    }

    private PastureRules.Facts facts(Tether v, UUID owner, long warnedAt, long nowMs, long graceMs) {
        PokemonPastureBlockEntity.Tethering t = v.t();
        Pokemon p = null;
        try { p = t.getPokemon(); } catch (RuntimeException ignored) {}
        boolean busy = false, ridden = false, inPc = false;
        UUID pid = null, powner = null, ptether = null;
        if (p != null) {
            pid = p.getUuid(); powner = p.getOwnerUUID(); ptether = p.getTetheringId();
            inPc = isInOwnerPc(p, owner);
            Entity ent = v.level().getEntity(t.getEntityId());
            if (ent instanceof PokemonEntity pe && pe.getPokemon() == p) {
                busy = pe.isBusy() || pe.isBattling();
                ridden = pe.isVehicle() || pe.isPassenger();
            }
        }
        return new PastureRules.Facts(t.getPlayerId(), t.getPokemonId(), t.getTetheringId(), pid, powner, ptether, inPc,
                busy, ridden, true, warnedAt, nowMs, graceMs);
    }

    private static boolean isInOwnerPc(Pokemon p, UUID owner) {
        StoreCoordinates<?> c = p.getStoreCoordinates().get();
        if (c == null || !(c.getStore() instanceof PCStore pc)) return false;
        try {
            for (PCStore s : Cobblemon.INSTANCE.getStorage().getPCs(owner, Guardian.get().server().registryAccess())) if (s == pc) return true;
        } catch (RuntimeException e) { return false; }
        return false;
    }

    private static String slot(Pokemon p) {
        StoreCoordinates<?> c = p.getStoreCoordinates().get();
        return c == null ? "none" : c.getStore().getUuid() + "@" + c.getPosition();
    }

    private boolean recall(Tether v) {
        Guardian g = Guardian.get();
        BlockEntity be = v.level().getBlockEntity(v.pasture());
        if (!(be instanceof PokemonPastureBlockEntity pasture)) return false;
        Pokemon p = v.t().getPokemon();
        if (p == null) return false;
        String before = slot(p);
        try {
            pasture.releasePokemon(v.t().getPokemonId());
        } catch (RuntimeException ex) {
            g.history("ERROR recalling " + v.t().getPokemonId() + ": " + ex);
            return false;
        }
        String after = slot(p);
        if (!before.equals(after)) {
            g.history("ERROR slot changed during recall of " + p.getUuid() + ": " + before + " -> " + after);
            Guardian.LOG.error("[Guardian] Slot changed during recall of {}: {} -> {}", p.getUuid(), before, after);
        } else {
            g.history("recalled " + p.getSpecies().getName() + " " + p.getUuid() + " of " + v.t().getPlayerName() + " (slot " + after + " unchanged)");
        }
        return true;
    }

    @Override public Map<UUID, Integer> pasturedCounts() { return counts; }
    @Override public Map<UUID, String> ownerNames() { return names; }

    @Override public void observePokemon(Entity e, long nowMs) {
        if (!GuardianConfig.LEFTOUT_ENABLED.get() || !(e instanceof PokemonEntity pe) || pe.getTethering() != null || pe.isBattleClone()) return;
        Pokemon p = pe.getPokemon();
        UUID owner = p.getOwnerUUID();
        if (owner == null || pe.getOwnerUUID() == null) return; // wild or NPC
        ServerPlayer op = Guardian.get().server().getPlayerList().getPlayer(owner);
        double r = GuardianConfig.LEFTOUT_DISTANCE.get();
        boolean far = op == null || op.level() != pe.level() || op.distanceToSqr(pe) > r * r;
        if (!far) { leftOut.remove(p.getUuid()); return; }
        seenFar.add(p.getUuid());
        LeftOut lo = leftOut.computeIfAbsent(p.getUuid(), k -> { LeftOut n = new LeftOut(); n.owner = owner; n.firstFarMs = nowMs; return n; });
        lo.level = (ServerLevel) pe.level();
        lo.species = p.getSpecies().getName();
        lo.pos = pe.blockPosition().getX() + " " + pe.blockPosition().getY() + " " + pe.blockPosition().getZ();
    }

    @Override public void finishLeftOutRound(long nowMs) {
        Guardian g = Guardian.get();
        leftOut.keySet().retainAll(seenFar);
        seenFar.clear();
        long warnAfter = GuardianConfig.LEFTOUT_WARN_MIN.get() * 60_000L, grace = GuardianConfig.LEFTOUT_GRACE_MIN.get() * 60_000L;
        boolean mayRecall = GuardianConfig.LEFTOUT_RECALL_ENABLED.get() && !g.dryRun();
        for (Map.Entry<UUID, LeftOut> e : new ArrayList<>(leftOut.entrySet())) {
            LeftOut lo = e.getValue();
            String ownerName = g.nameOf(lo.owner);
            if (g.isExempt(lo.owner, ownerName)) continue;
            if (lo.warnedMs == 0) {
                if (nowMs - lo.firstFarMs < warnAfter) continue;
                lo.warnedMs = nowMs;
                g.messenger().tell(lo.owner, GuardianConfig.LEFTOUT_WARNING.get().replace("%pokemon%", lo.species).replace("%pos%", lo.pos)
                        .replace("%grace%", String.valueOf(GuardianConfig.LEFTOUT_GRACE_MIN.get())));
                g.history("left-out warning -> " + ownerName + ": " + lo.species + " at " + lo.pos);
                continue;
            }
            if (nowMs - lo.warnedMs < grace) continue;
            if (!mayRecall) {
                if (nowMs - lo.warnedMs < grace + 60_000) g.history("[warn-only] would recall left-out " + lo.species + " of " + ownerName + " at " + lo.pos);
                continue;
            }
            if (recallLeftOut(e.getKey(), lo, ownerName)) leftOut.remove(e.getKey());
        }
    }

    /** Recall to party: the Pokémon never left its party slot while out; recall only removes the entity. */
    private boolean recallLeftOut(UUID pokemonId, LeftOut lo, String ownerName) {
        Guardian g = Guardian.get();
        if (!(lo.level.getEntity(pokemonId) instanceof PokemonEntity pe)) return true; // already gone
        Pokemon p = pe.getPokemon();
        StoreCoordinates<?> c = p.getStoreCoordinates().get();
        boolean inParty = c != null && c.getStore() instanceof com.cobblemon.mod.common.api.storage.party.PlayerPartyStore party && lo.owner.equals(party.getPlayerUUID());
        if (!p.getUuid().equals(pokemonId) || !lo.owner.equals(p.getOwnerUUID()) || !inParty || pe.isBusy() || pe.isBattling() || pe.isVehicle()) {
            g.history("left-out skip " + p.getSpecies().getName() + " of " + ownerName + ": identity/party check failed or busy");
            return true;
        }
        String before = slot(p);
        pe.recallWithAnimation().whenComplete((res, ex) -> g.server().execute(() -> {
            String after = slot(p);
            if (ex != null) g.history("ERROR recalling left-out " + pokemonId + ": " + ex);
            else if (!before.equals(after)) { g.history("ERROR party slot changed for " + pokemonId + ": " + before + " -> " + after); Guardian.LOG.error("[Guardian] party slot changed {} {} -> {}", pokemonId, before, after); }
            else g.history("recalled left-out " + p.getSpecies().getName() + " of " + ownerName + " to party (slot " + after + " unchanged)");
        }));
        g.messenger().tell(lo.owner, "Your " + p.getSpecies().getName() + " was returned to your party (same slot).");
        return true;
    }

    @Override public int leftOutCount() { return leftOut.size(); }
    @Override public List<PastureInfo> pastures() { return lastPastures; }

    private PastureInfo describePasture(ServerLevel level, BlockPos pos, PokemonPastureBlockEntity pasture, boolean virtual) {
        List<PastureClassifier.Mon> mons = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        UUID owner = pasture.getOwnerId();
        for (PokemonPastureBlockEntity.Tethering t : pasture.getTetheredPokemon()) {
            if (owner == null) owner = t.getPlayerId();
            Pokemon p = null;
            try { p = t.getPokemon(); } catch (RuntimeException ignored) {}
            if (p == null) { try { if (level.getEntity(t.getEntityId()) instanceof PokemonEntity pe) p = pe.getPokemon(); } catch (RuntimeException ignored) {} }
            if (p == null) { labels.add("? (not loaded, owner offline?)"); mons.add(new PastureClassifier.Mon(PastureClassifier.UNRESOLVED, Set.of())); continue; }
            Set<String> groups = new HashSet<>();
            for (var eg : p.getForm().getEggGroups()) groups.add(eg.name());
            mons.add(new PastureClassifier.Mon(p.getGender().name(), groups));
            String g = switch (p.getGender().name()) { case "MALE" -> " ♂"; case "FEMALE" -> " ♀"; default -> ""; };
            labels.add((p.getShiny() ? "★ " : "") + p.getSpecies().getName() + g + " Lv" + p.getLevel());
        }
        PastureClassifier.Use use = PastureClassifier.classify(mons, GuardianConfig.PASTURE_BREEDING_MAX.get(), GuardianConfig.PASTURE_DITTO_PAIR.get());
        return new PastureInfo(level.dimension(), pos.immutable(), owner, owner == null ? "unknown" : Guardian.get().nameOf(owner), virtual, use, labels);
    }

    private void enforceBreedingOnly(long nowMs) {
        Guardian g = Guardian.get();
        if (!GuardianConfig.PASTURE_BREEDING_ONLY.get()) return;
        long cd = GuardianConfig.PASTURE_FARM_COOLDOWN_H.get() * 3_600_000L;
        Map<UUID, List<PastureInfo>> byOwner = new HashMap<>();
        for (PastureInfo p : lastPastures) {
            if (p.virtual() || p.use() != PastureClassifier.Use.FARMING || p.owner() == null) continue;
            if (g.isExempt(p.owner(), p.ownerName())) continue;
            byOwner.computeIfAbsent(p.owner(), k -> new ArrayList<>()).add(p);
        }
        for (Map.Entry<UUID, List<PastureInfo>> e : byOwner.entrySet()) {
            if (!farmCooldown.tryAcquire(e.getKey().toString(), nowMs, cd)) continue;
            List<PastureInfo> ps = e.getValue();
            PastureInfo p = ps.get(0);
            String pos = p.coords() + (ps.size() > 1 ? " (and " + (ps.size() - 1) + " more)" : "");
            g.messenger().tell(p.owner(), GuardianConfig.PASTURE_FARM_WARNING.get().replace("%pos%", pos)
                    .replace("%count%", String.valueOf(p.mons().size())).replace("%rule%", GuardianConfig.PASTURE_RULE.get()));
            int n = g.state().incFarmWarnings("pasture-farming|" + p.owner());
            g.history("pasture farming warning -> " + p.ownerName() + ": " + ps.size() + " farming pasture(s), first at " + p.level().location() + " " + p.coords() + " (warning #" + n + ")");
            if (n >= GuardianConfig.PASTURE_FARM_REPORT_AFTER.get() && reportCooldown.tryAcquire(p.owner().toString(), nowMs, 86_400_000L))
                g.messenger().staff(p.ownerName() + " keeps farming in regular pastures: " + ps.size() + " now, first at " + p.level().location() + " " + p.coords() + " (" + n + " warnings, rule " + GuardianConfig.PASTURE_RULE.get() + ")");
        }
    }
    @Override public Map<UUID, Integer> virtualCounts() { return lastVirtual; }

    @Override public String describeOwned(Entity e) {
        if (!(e instanceof PokemonEntity pe)) return null;
        Pokemon p = pe.getPokemon();
        UUID owner = p.getOwnerUUID();
        if (owner == null) return null;
        String name = Guardian.get().nameOf(owner);
        return p.getSpecies().getName() + " (" + name + (pe.getTethering() != null ? ", pastured" : ", out of ball") + ")";
    }
}
