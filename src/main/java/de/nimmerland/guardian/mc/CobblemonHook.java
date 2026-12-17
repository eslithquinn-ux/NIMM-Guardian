package de.nimmerland.guardian.mc;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/** Implemented only when Cobblemon is loaded, so Guardian itself has no hard dependency on it. */
public interface CobblemonHook {
    boolean isPokemon(Entity e);
    /** [owned, rare, busy] for a Pokémon entity. */
    boolean[] pokemonFlags(Entity e);
    /** Inspect pastures at these positions. Bounded by the caller. */
    void processPastures(ServerLevel level, List<BlockPos> pastures, long nowMs);
    /** Called after all levels of one scan were processed. */
    void finishPastureRound(long nowMs);
    Map<UUID, Integer> pasturedCounts();
    Map<UUID, String> ownerNames();
    /** "Species (owner name, pastured|out)" for an owned Pokémon entity, else null. */
    String describeOwned(Entity e);
    /** Called for every scanned entity that is a Pokémon. */
    void observePokemon(Entity e, long nowMs);
    /** After a full scan: warn / recall sent-out Pokémon left far from their owner. */
    void finishLeftOutRound(long nowMs);
    int leftOutCount();
    /** All loaded pastures from the last complete scan (regular and virtual). */
    List<PastureInfo> pastures();
    /** Pokémon in Virtual Pastures (VirtualLoot) per owner, from the last scan. */
    Map<UUID, Integer> virtualCounts();
}
