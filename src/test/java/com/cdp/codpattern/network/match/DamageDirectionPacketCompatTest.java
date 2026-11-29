package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomId;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

public final class DamageDirectionPacketCompatTest {
    private DamageDirectionPacketCompatTest() {
    }

    public static void main(String[] args) {
        RoomId room = RoomId.of("frontline", "训练场");
        float bearing = -179.75F;
        DamageDirectionPacket packet = new DamageDirectionPacket(room, bearing);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            packet.encode(buf);
            buf.markReaderIndex();
            if (!RoomId.read(buf).equals(room) || buf.readFloat() != bearing || buf.isReadable()) {
                throw new AssertionError("Damage direction payload must contain only room identity and world yaw");
            }
            buf.resetReaderIndex();
            if (!packet.equals(DamageDirectionPacket.decode(buf))) {
                throw new AssertionError("Damage direction packet must round-trip across the network");
            }
        } finally {
            buf.release();
        }
    }
}
