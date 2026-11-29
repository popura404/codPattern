package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record DamageDirectionPacket(RoomId roomId, float worldYaw) {
    public void encode(FriendlyByteBuf buf) {
        roomId.write(buf);
        buf.writeFloat(worldYaw);
    }

    public static DamageDirectionPacket decode(FriendlyByteBuf buf) {
        return new DamageDirectionPacket(RoomId.read(buf), buf.readFloat());
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ClientPacketBridge.damageDirection(roomId, worldYaw);
        ctx.get().setPacketHandled(true);
    }
}
