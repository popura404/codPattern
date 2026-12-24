package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.match.RequestRoomPreviewRosterPacket;
import com.cdp.codpattern.network.match.RoomPreviewRosterPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

public final class SelectedRoomPreviewCompatTest {
    private static final String A = "frontline|arena";
    private static final String B = "teamdeathmatch|arena";
    private static final Map<String, List<PlayerInfo>> NINE = Map.of("kortac", IntStream.range(0, 9)
            .mapToObj(i -> new PlayerInfo(new UUID(0, i), "user" + i, false, 0, 0, 0, true, false, 40)).toList());

    private SelectedRoomPreviewCompatTest() {}

    public static void main(String[] args) {
        int[] counts = new int[3];
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            new RequestRoomPreviewRosterPacket(A).encode(bytes);
            new RoomPreviewRosterPacket(A, 1, NINE).encode(bytes);
            for (int round = 0; round < counts.length; round++) {
                counts[round] = minute();
                System.out.println("PREVIEW 60s 20Hz summary=10 visible=9 requests=" + counts[round]
                        + " payloadBytes=" + counts[round] * bytes.readableBytes());
            }
        } finally {
            bytes.release();
        }
        for (int count : counts) require(count == 24, "persistent count mismatch caused repeated refresh");
        var lobby = lobby(10);
        var preview = new SelectedRoomPreviewState();
        preview.updateSelection(A, lobby, 0);
        require(due(preview, 0, 10), "first request at zero");
        preview.beginRosterLoading(0);
        preview.applyRoster(A, 0, NINE, 0);
        require(preview.hasRosterSnapshot() && !due(preview, 0, 10), "version and timestamp zero are valid");
        preview.clearRoster();
        preview.beginRosterLoading(0);
        require(!due(preview, 899, 10) && due(preview, 900, 10), "dropped first request retries at 900 ms");
        preview.beginRosterLoading(900);
        preview.applyRoster(A, 7, NINE, 901);
        require(!due(preview, 3400, 10) && due(preview, 3401, 10), "normal refresh at 2500 ms");
        preview.syncFromLobby(lobby(11), 3402);
        preview.beginRosterLoading(3402);
        preview.syncFromLobby(lobby(12), 3403);
        preview.applyRoster(A, 7, NINE, 3404);
        require(due(preview, 3404, 12), "count changed during request needs one follow-up");
        preview.beginRosterLoading(3404);
        preview.applyRoster(A, 7, Map.of(), 3405);
        require(preview.totalPlayerCount() == 0 && !due(preview, 3405, 12),
                "same-version preview is a full response even when the room is empty");
        preview.beginRosterLoading(3406);
        require(!due(preview, 4305, 12) && due(preview, 4306, 12),
                "forced refresh of an existing snapshot still retries on loss");
        preview.updateSelection(B, lobby, 4307);
        require(!preview.hasRosterSnapshot() && due(preview, 4307, 3), "switch clears previous timer");
        preview.beginRosterLoading(4307);
        preview.applyRoster(A, 100, NINE, 4308);
        require(preview.isRosterLoading() && !preview.hasRosterSnapshot(), "old room cannot finish another request");
        preview.applyRoster(B, 1, Map.of(), 4309);
        preview.applyRoster(A, 101, NINE, 4310);
        preview.applyRoster(B, 0, NINE, 4311);
        require(preview.rosterVersion() == 1 && preview.totalPlayerCount() == 0
                && preview.lastRosterUpdatedAtMs() == 4309, "old mode or older unsolicited version must not leak");
        preview.clear();
        require(!due(preview, 10000, 0), "cleared selection cannot poll");
        System.out.println("PASS preview refresh, retry, version and room isolation");
    }

    private static int minute() {
        var preview = new SelectedRoomPreviewState();
        preview.updateSelection(A, lobby(10), 0);
        int requests = 0;
        for (long now = 0; now < 60_000; now += 50) {
            if (!due(preview, now, 10)) continue;
            preview.beginRosterLoading(now);
            preview.applyRoster(A, ++requests, NINE, now);
        }
        require(preview.totalPlayerCount() == 9 && preview.rosterVersion() == requests, "latest visible rows");
        return requests;
    }

    private static LobbySummaryState lobby(int count) {
        var state = new LobbySummaryState();
        state.applySnapshot(Map.of(A, new ModeRoomData("frontline", "arena", "WAITING", count, 16,
                Map.of(), Map.of(), 0, true), B, new ModeRoomData("teamdeathmatch", "arena", "WAITING", 3, 16,
                Map.of(), Map.of(), 0, true)), 1, 0);
        return state;
    }

    private static boolean due(SelectedRoomPreviewState preview, long now, int count) {
        return preview.shouldRequestRoster(now, count, 2500, 900);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
