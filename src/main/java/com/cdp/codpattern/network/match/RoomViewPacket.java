package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomViewFrame;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.client.ClientRoomViews;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

/** Legacy constructors can still create one payload and send it to multiple members. */
public abstract class RoomViewPacket implements Cloneable {
    private ServerRoomViews.Source source;
    private RoomViewFrame frame;

    protected final void captureOrigin(String roomKeyOrMapName) {
        source = ServerRoomViews.source(roomKeyOrMapName);
    }

    protected final void captureOrigin() {
        source = ServerRoomViews.source(null);
    }

    protected final void useOrigin(ServerRoomViews.Source origin) { source = origin; }

    /** A recipient copy shares its read-only gameplay payload, but owns its wire envelope. */
    public final RoomViewPacket forViewer(ServerPlayer player) {
        RoomViewFrame recipient = stamp(player, source);
        if (recipient == null) return null;
        try {
            RoomViewPacket copy = (RoomViewPacket) super.clone();
            copy.frame = recipient;
            return copy;
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    protected RoomViewFrame stamp(ServerPlayer player, ServerRoomViews.Source origin) {
        return ServerRoomViews.frame(player, origin);
    }

    protected final void writeFrame(FriendlyByteBuf buf) {
        buf.writeNullable(frame, (b, value) -> value.write(b));
    }

    protected final void readFrame(FriendlyByteBuf buf) {
        frame = buf.readNullable(RoomViewFrame::read);
    }

    protected final boolean acceptFrame(String stream) {
        return ClientRoomViews.accept(frame, stream);
    }

    public final RoomViewFrame frame() { return frame; }
}
