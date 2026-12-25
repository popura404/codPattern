package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.port.ModeRosterPort;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public final class PreviewRequestCompatTest {
    private PreviewRequestCompatTest() {}

    public static void main(String[] args) {
        var requests = new RequestRoomPreviewRosterPacket.PreviewRequests();
        var port = new Port();
        var requester = new UUID(1, 2);
        var a = RoomId.of("frontline", "same");
        var b = RoomId.of("teamdeathmatch", "same");
        int published = 0;
        for (int i = 0; i < 100; i++) {
            if (requests.first(0, requester, 1, a, null, port)) published++;
        }
        if (published != 1) throw new AssertionError("same tick request burst delivered " + published + " times");
        if (!requests.first(0, requester, 1, b, null, port)
                || !requests.first(0, new UUID(2, 3), 2, a, null, port)
                || !requests.first(0, requester, 3, a, null, port)
                || requests.first(0, requester, 1, a, null, port)
                || !requests.first(0, requester, 1, a, new UUID(4, 5), port)
                || !requests.first(0, requester, 1, a, null, new Port())
                || !requests.first(1, requester, 1, a, null, port)
                || !new RequestRoomPreviewRosterPacket.PreviewRequests().first(1, requester, 1, a, null, port)) {
            throw new AssertionError("preview scope must include connection, room, generation, registration and tick");
        }
        System.out.println("PASS preview request burst 100 -> 1 and requester / room / tick isolation");
    }

    private static final class Port implements ModeRosterPort {
        public void requestRosterResync(ServerPlayer player) {}
        public void requestRosterPreview(ServerPlayer player) {}
    }
}
