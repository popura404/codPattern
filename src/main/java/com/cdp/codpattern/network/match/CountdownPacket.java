package com.cdp.codpattern.network.match;

import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class CountdownPacket extends RoomViewPacket {
    private final int countdown;
    private final boolean blackout;

    public CountdownPacket(int countdown, boolean blackout) {
        captureOrigin();
        this.countdown = countdown;
        this.blackout = blackout;
    }

    public CountdownPacket(FriendlyByteBuf buf) {
        this.countdown = buf.readInt();
        this.blackout = buf.readBoolean();
        if (buf.isReadable()) readFrame(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeInt(countdown);
        buf.writeBoolean(blackout);
        if (frame() != null) writeFrame(buf);
    }

    public static CountdownPacket decode(FriendlyByteBuf buf) {
        return new CountdownPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (acceptFrame("countdown")) ClientPacketBridge.countdown(countdown, blackout);
        });
        ctx.get().setPacketHandled(true);
    }
}
