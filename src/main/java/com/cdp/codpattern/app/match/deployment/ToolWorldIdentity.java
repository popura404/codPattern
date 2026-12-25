package com.cdp.codpattern.app.match.deployment;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.UUID;

/** Stable even if a server address is reused for another save. No map or rule file is touched. */
final class ToolWorldIdentity extends SavedData {
    private final UUID id;

    private ToolWorldIdentity(CompoundTag tag) {
        boolean known = tag.hasUUID("id");
        id = known ? tag.getUUID("id") : UUID.randomUUID();
        if (!known) setDirty();
    }

    static UUID get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(ToolWorldIdentity::new,
                () -> new ToolWorldIdentity(new CompoundTag()), "codpattern_tool_world").id;
    }

    @Override public CompoundTag save(CompoundTag tag) {
        tag.putUUID("id", id);
        return tag;
    }
}
