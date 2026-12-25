package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentResult;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record DeploymentReceipt(UUID session, UUID operation, DeploymentResult result) {
    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(session);
        buf.writeUUID(operation);
        buf.writeBoolean(result.room() != null);
        if (result.room() != null) MapAdminData.writeRoom(buf, result.room());
        buf.writeUtf(result.revision(), 128);
        buf.writeUtf(result.error(), 128);
        buf.writeUtf(result.target(), 128);
    }

    public static DeploymentReceipt decode(FriendlyByteBuf buf) {
        if (buf.readableBytes() > 2048) throw new IllegalArgumentException("Oversize receipt");
        var receipt = new DeploymentReceipt(buf.readUUID(), buf.readUUID(), new DeploymentResult(
                buf.readBoolean() ? MapAdminData.readRoom(buf) : null, buf.readUtf(128), buf.readUtf(128), buf.readUtf(128)));
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing receipt data");
        return receipt;
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ClientPacketBridge.deploymentReceipt(ctx.get().getNetworkManager(), this);
        ctx.get().setPacketHandled(true);
    }
}
