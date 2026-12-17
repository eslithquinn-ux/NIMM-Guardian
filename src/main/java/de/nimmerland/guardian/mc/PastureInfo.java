package de.nimmerland.guardian.mc;

import de.nimmerland.guardian.core.PastureClassifier;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Snapshot of one loaded pasture for the GUI and commands. */
public record PastureInfo(ResourceKey<Level> level, BlockPos pos, UUID owner, String ownerName, boolean virtual,
                          PastureClassifier.Use use, List<String> mons) {
    public String coords() { return pos.getX() + " " + pos.getY() + " " + pos.getZ(); }
}
