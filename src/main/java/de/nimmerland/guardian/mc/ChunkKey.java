package de.nimmerland.guardian.mc;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

public record ChunkKey(ResourceKey<Level> level, long pos) {
    public String describe() {
        ChunkPos p = new ChunkPos(pos);
        return level.location() + " chunk " + p.x + "," + p.z + " (block " + p.getMiddleBlockX() + ", " + p.getMiddleBlockZ() + ")";
    }
}
