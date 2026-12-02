package com.cdp.codpattern.app.match.model;

import net.minecraft.network.FriendlyByteBuf;
import java.util.UUID;
import java.util.Objects;

/** The server grants a different membership on every entry, including re-entry in the same match. */
public record RoomViewContext(UUID viewer, RoomId room, UUID generation, UUID membership) {
    public RoomViewContext {
        Objects.requireNonNull(viewer);
        Objects.requireNonNull(room);
        Objects.requireNonNull(generation);
        Objects.requireNonNull(membership);
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeUUID(viewer);
        room.write(buf);
        buf.writeUUID(generation);
        buf.writeUUID(membership);
    }

    public static RoomViewContext read(FriendlyByteBuf buf) {
        return new RoomViewContext(buf.readUUID(), RoomId.read(buf), buf.readUUID(), buf.readUUID());
    }
}
