package com.cdp.codpattern.mixin.accessor;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Use vanilla's full-chunk save, including Forge data and save events. */
@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
    @Invoker("save")
    boolean codpattern$save(ChunkAccess chunk);
}
