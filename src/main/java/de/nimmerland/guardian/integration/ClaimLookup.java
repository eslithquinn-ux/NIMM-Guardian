package de.nimmerland.guardian.integration;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Who owns the claim at a position. v0.1 ships without a concrete claim-mod adapter (the server's
 * claim mod API was not verified yet), so the default answers empty and FarmWatch falls back to
 * the nearest player.
 */
public interface ClaimLookup {
    Optional<UUID> ownerAt(ServerLevel level, BlockPos pos);

    ClaimLookup NONE = (level, pos) -> Optional.empty();
}
