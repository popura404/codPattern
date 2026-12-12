package com.cdp.codpattern.app.match.model;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;

/** Block-aligned X/Z extents, with exclusive upper bounds. Safe on the dedicated server. */
public record MinimapArea(ResourceLocation dimension, int minX, int minZ, int maxX, int maxZ) {
    public static MinimapArea fromBlockBounds(ResourceLocation dimension, AABB bounds) {
        return new MinimapArea(dimension, (int) bounds.minX, (int) bounds.minZ, (int) bounds.maxX, (int) bounds.maxZ);
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeResourceLocation(dimension);
        buf.writeInt(minX).writeInt(minZ).writeInt(maxX).writeInt(maxZ);
    }

    public static MinimapArea read(FriendlyByteBuf buf) {
        return new MinimapArea(buf.readResourceLocation(), buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt());
    }
}
