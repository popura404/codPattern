package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.client.ClientRoomViews;
import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class LeaveRoomPacket {
    private final RoomViewContext view;
    public LeaveRoomPacket() {
        this(ClientRoomViews.current());
    }

    public LeaveRoomPacket(RoomViewContext view) {
        this.view = view;
    }

    public LeaveRoomPacket(FriendlyByteBuf buf) {
        this.view = buf.readNullable(RoomViewContext::read);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeNullable(view, (b, value) -> value.write(b));
    }

    public static LeaveRoomPacket decode(FriendlyByteBuf buf) {
        return new LeaveRoomPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null || !ServerRoomViews.accepts(player, view)) {
                return;
            }
            ServerRoomViews.request(player, () -> {
                var result = ModeRoomInteractionService.leaveRoom(player);
                if (result.success()) {
                    ServerRoomViews.departed(player, view.room());
                    CodTdmRoomManager.getInstance().markRoomListDirty();
                }
                ModNetworkChannel.sendToPlayer(new LeaveRoomResultPacket(result.success(), result.roomKey(),
                        result.code(), result.message(), view), player);
                return result.success();
            });
        });
        ctx.get().setPacketHandled(true);
    }
}
