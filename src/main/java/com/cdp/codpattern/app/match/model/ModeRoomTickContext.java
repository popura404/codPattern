package com.cdp.codpattern.app.match.model;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.Optional;
import java.util.UUID;

/** level is the room dimension. gameTime is the shared overworld clock used for server deadlines. */
public record ModeRoomTickContext(
        MinecraftServer server,
        ServerLevel level,
        RoomId roomId,
        long gameTime,
        Optional<UUID> generation
) {
    /** Binary compatibility for existing addons constructing a context for a local tick. */
    public ModeRoomTickContext(MinecraftServer server, ServerLevel level, RoomId roomId, long gameTime) {
        this(server, level, roomId, gameTime, Optional.empty());
    }
}
