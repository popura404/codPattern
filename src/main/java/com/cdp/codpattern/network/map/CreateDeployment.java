package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentCreation;
import com.cdp.codpattern.app.match.deployment.DeploymentWrites;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record CreateDeployment(UUID session, UUID operation, long sequence, DeploymentCreation data) {
    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(session);
        buf.writeUUID(operation);
        buf.writeVarLong(sequence);
        buf.writeUtf(data.mode(), 128);
        buf.writeUtf(data.name(), 64);
        DeploymentWire.writeHit(buf, data.first());
        DeploymentWire.writeHit(buf, data.second());
        buf.writeBoolean(data.minY() != null);
        if (data.minY() != null) {
            buf.writeInt(data.minY());
            buf.writeInt(data.maxY());
        }
    }

    public static CreateDeployment decode(FriendlyByteBuf buf) {
        if (buf.readableBytes() > 1024) throw new IllegalArgumentException("Oversize map creation request");
        UUID session = buf.readUUID(), operation = buf.readUUID();
        long sequence = buf.readVarLong();
        String mode = buf.readUtf(128), name = buf.readUtf(64);
        var first = DeploymentWire.readHit(buf);
        var second = DeploymentWire.readHit(buf);
        boolean custom = buf.readBoolean();
        var data = new DeploymentCreation(mode, name, first, second, custom ? buf.readInt() : null,
                custom ? buf.readInt() : null);
        if (buf.isReadable() || sequence <= 0) throw new IllegalArgumentException("Invalid map creation request");
        return new CreateDeployment(session, operation, sequence, data);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        var player = ctx.get().getSender();
        if (player != null) DeploymentWrites.create(player, this);
        ctx.get().setPacketHandled(true);
    }
}
