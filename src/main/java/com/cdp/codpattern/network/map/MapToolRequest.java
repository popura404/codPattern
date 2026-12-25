package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.*;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record MapToolRequest(Action action, UUID token, long sequence, ToolKind kind, ToolSource source, RoomId room) {
    public enum Action { OPEN, READ, CLOSE }

    public MapToolRequest {
        if (sequence <= 0 || (action == Action.READ) != (room != null)) throw new IllegalArgumentException("Invalid tool request");
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(action);
        buf.writeUUID(token);
        buf.writeVarLong(sequence);
        buf.writeEnum(kind);
        buf.writeEnum(source);
        if (room != null) MapAdminData.writeRoom(buf, room);
    }

    public static MapToolRequest decode(FriendlyByteBuf buf) {
        if (buf.readableBytes() > 1024) throw new IllegalArgumentException("Oversize request");
        var action = buf.readEnum(Action.class);
        var result = new MapToolRequest(action, buf.readUUID(), buf.readVarLong(), buf.readEnum(ToolKind.class),
                buf.readEnum(ToolSource.class), action == Action.READ ? MapAdminData.readRoom(buf) : null);
        if (buf.isReadable()) throw new IllegalArgumentException("Unexpected request content");
        return result;
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        var sender = ctx.get().getSender();
        if (sender != null) DeploymentSessionService.receive(sender, this);
        ctx.get().setPacketHandled(true);
    }
}
