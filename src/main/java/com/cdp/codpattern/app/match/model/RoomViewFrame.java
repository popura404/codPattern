package com.cdp.codpattern.app.match.model;

import net.minecraft.network.FriendlyByteBuf;

/** Sequence is assigned when the producer creates the packet, including when two updates share a tick. */
public record RoomViewFrame(RoomViewContext context, long sequence) {
    public void write(FriendlyByteBuf buf) {
        context.write(buf);
        buf.writeVarLong(sequence);
    }

    public static RoomViewFrame read(FriendlyByteBuf buf) {
        return new RoomViewFrame(RoomViewContext.read(buf), buf.readVarLong());
    }
}
