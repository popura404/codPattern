package com.cdp.codpattern.network.match;

import com.cdp.codpattern.network.handler.ClientPacketBridge;
import com.cdp.codpattern.app.match.model.RoomViewContext;
import com.cdp.codpattern.client.ClientRoomViews;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;
import java.util.UUID;

public class JoinRoomResultPacket {
    private final boolean success;
    private final String roomKey;
    private final String reasonCode;
    private final String reasonMessage;
    private final UUID requestId;
    private final RoomViewContext view;

    public JoinRoomResultPacket(boolean success, String roomKey, String reasonCode, String reasonMessage) {
        this(success, roomKey, reasonCode, reasonMessage, null, null);
    }

    public JoinRoomResultPacket(boolean success, String roomKey, String reasonCode, String reasonMessage,
                                UUID requestId, RoomViewContext view) {
        this.requestId = requestId;
        this.view = view;
        this.success = success;
        this.roomKey = roomKey == null ? "" : roomKey;
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.reasonMessage = reasonMessage == null ? "" : reasonMessage;
    }

    public JoinRoomResultPacket(FriendlyByteBuf buf) {
        this.success = buf.readBoolean();
        this.roomKey = buf.readUtf();
        this.reasonCode = buf.readUtf();
        this.reasonMessage = buf.readUtf();
        this.requestId = buf.readNullable(FriendlyByteBuf::readUUID);
        this.view = buf.readNullable(RoomViewContext::read);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(success);
        buf.writeUtf(roomKey);
        buf.writeUtf(reasonCode);
        buf.writeUtf(reasonMessage);
        buf.writeNullable(requestId, FriendlyByteBuf::writeUUID);
        buf.writeNullable(view, (b, value) -> value.write(b));
    }

    public static JoinRoomResultPacket decode(FriendlyByteBuf buf) {
        return new JoinRoomResultPacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            var previous = ClientRoomViews.current();
            if (ClientRoomViews.joinResult(requestId, roomKey, success, view)) {
                if (success && previous != null && !previous.equals(view)) ClientPacketBridge.roomViewChanged(previous, view);
                ClientPacketBridge.joinRoomResult(success, roomKey, reasonCode, reasonMessage);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
