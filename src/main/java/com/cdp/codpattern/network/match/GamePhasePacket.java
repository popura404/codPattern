package com.cdp.codpattern.network.match;

import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class GamePhasePacket extends RoomViewPacket {
    private final String phase;
    private final int remainingTicks;

    public GamePhasePacket(String phase, int remainingTicks) {
        captureOrigin();
        this.phase = phase;
        this.remainingTicks = remainingTicks;
    }

    public GamePhasePacket(FriendlyByteBuf buf) {
        this.phase = buf.readUtf();
        this.remainingTicks = buf.readInt();
        if (buf.isReadable()) readFrame(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(phase);
        buf.writeInt(remainingTicks);
        if (frame() != null) writeFrame(buf);
    }

    public static GamePhasePacket decode(FriendlyByteBuf buf) {
        return new GamePhasePacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (acceptFrame("phase")) ClientPacketBridge.gamePhase(phase, remainingTicks);
        });
        ctx.get().setPacketHandled(true);
    }
}
