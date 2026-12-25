package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record MapToolReply(UUID token, long sequence, ToolGrant grant, String error) {
    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(token);
        buf.writeVarLong(sequence);
        buf.writeBoolean(grant != null);
        if (grant != null) {
            buf.writeUUID(grant.session());
            buf.writeEnum(grant.kind());
            buf.writeEnum(grant.source());
            buf.writeUtf(grant.dimension(), 128);
            buf.writeUUID(grant.world());
        }
        buf.writeUtf(error, 64);
    }

    public static MapToolReply decode(FriendlyByteBuf buf) {
        return new MapToolReply(buf.readUUID(), buf.readVarLong(), buf.readBoolean()
                ? new ToolGrant(buf.readUUID(), buf.readEnum(ToolKind.class), buf.readEnum(ToolSource.class),
                    buf.readUtf(128), buf.readUUID()) : null, buf.readUtf(64));
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ClientPacketBridge.toolReply(ctx.get().getNetworkManager(), this);
        ctx.get().setPacketHandled(true);
    }
}
