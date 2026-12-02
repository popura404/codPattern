package com.cdp.codpattern.network.match;

import com.cdp.codpattern.network.handler.ClientPacketBridge;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.client.ClientRoomViews;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class LeaveRoomResultPacket {
    private final boolean success;
    private final String roomKey;
    private final String reasonCode;
    private final String reasonMessage;
    private final RoomViewContext view;

    public LeaveRoomResultPacket(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        this(success, roomKey, reasonCode, reasonMessage, null);
    }

    public LeaveRoomResultPacket(boolean success, String roomKey, String reasonCode, String reasonMessage, RoomViewContext view) {
        this.view = view;
        this.success = success;
        this.roomKey = roomKey == null ? "" : roomKey;
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.reasonMessage = reasonMessage == null ? "" : reasonMessage;
    }

    public LeaveRoomResultPacket(FriendlyByteBuf buf) {
        this.success = buf.readBoolean();
        this.roomKey = buf.readUtf();
        this.reasonCode = buf.readUtf();
        this.reasonMessage = buf.readUtf();
        this.view = buf.readNullable(RoomViewContext::read);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(success);
        buf.writeUtf(roomKey);
        buf.writeUtf(reasonCode);
        buf.writeUtf(reasonMessage);
        buf.writeNullable(view, (b, value) -> value.write(b));
    }

    public static LeaveRoomResultPacket decode(FriendlyByteBuf buf) {
        return new LeaveRoomResultPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (ClientRoomViews.leaveResult(view, success))
                ClientPacketBridge.leaveRoomResult(success, roomKey, reasonCode, reasonMessage);
        });
        ctx.get().setPacketHandled(true);
    }
}
