package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class SetReadyStatePacket {
    private final RoomViewContext view;
    private final boolean ready;

    public SetReadyStatePacket(boolean ready) {
        this(ready, ClientRoomViews.current());
    }

    public SetReadyStatePacket(boolean ready, RoomViewContext view) {
        this.view = view;
        this.ready = ready;
    }

    public SetReadyStatePacket(FriendlyByteBuf buf) {
        this.view = buf.readNullable(RoomViewContext::read);
        this.ready = buf.readBoolean();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeNullable(view, (b, value) -> value.write(b));
        buf.writeBoolean(ready);
    }

    public static SetReadyStatePacket decode(FriendlyByteBuf buf) {
        return new SetReadyStatePacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null || !ServerRoomViews.accepts(player, view)) {
                return;
            }
            player.sendSystemMessage(ModeRoomInteractionService.setReadyState(player, ready));
        });
        ctx.get().setPacketHandled(true);
    }
}
