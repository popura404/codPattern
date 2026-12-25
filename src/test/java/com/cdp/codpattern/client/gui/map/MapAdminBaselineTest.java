package com.cdp.codpattern.client.gui.map;

import com.cdp.codpattern.app.match.management.MapNameValidation;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.screen.EndTeleportDraft;
import com.cdp.codpattern.network.map.MapAdminData;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.mc.MuiScreen;
import icyllis.modernui.mc.ScreenCallback;
import icyllis.modernui.view.KeyEvent;
import io.netty.buffer.Unpooled;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.*;

/** Headless ABI and state checks. A Forge client is still needed for actual UIManager input and rendering. */
public final class MapAdminBaselineTest {
    public static void main(String[] args) {
        emptyHost();
        drafts();
        requestWire();
    }

    private static void emptyHost() {
        var host = new EmptyHost();
        var callback = host.getCallback();
        check(host.self() == host && host.getFragment() == host.getFragment(), "stable surface");
        check(!host.isPauseScreen() && !callback.isPauseScreen(), "non-pausing host");
        check(!host.shouldCloseOnEsc(), "prevent a parallel vanilla close");
        var escape = KeyEvent.obtain(1, KeyEvent.ACTION_DOWN, KeyEvent.KEY_ESCAPE, 0, 0, 1, 0);
        var typing = KeyEvent.obtain(2, KeyEvent.ACTION_DOWN, KeyEvent.KEY_E, 0, 0, 18, 0);
        try {
            check(!callback.isBackKey(typing.getKeyCode(), typing), "inventory key can be typed");
            check(callback.isBackKey(escape.getKeyCode(), escape), "Escape routed to callback");
            check(!callback.shouldClose() && host.backCount == 1, "defer close for draft guard");
        } finally {
            escape.recycle();
            typing.recycle();
        }
    }

    private static final class EmptyHost extends Screen implements MuiScreen {
        private final Fragment fragment = new Fragment();
        private int backCount;
        private final ScreenCallback callback = new ScreenCallback() {
            @Override public boolean isBackKey(int key, KeyEvent event) { return key == KeyEvent.KEY_ESCAPE; }
            @Override public boolean shouldClose() { onBackPressed(); return false; }
        };
        EmptyHost() { super(Component.empty()); }
        @Override public boolean isPauseScreen() { return false; }
        @Override public boolean shouldCloseOnEsc() { return false; }
        @Override public Screen self() { return this; }
        @Override public Fragment getFragment() { return fragment; }
        @Override public ScreenCallback getCallback() { return callback; }
        @Override public Screen getPreviousScreen() { return null; }
        @Override public boolean isMenuScreen() { return false; }
        @Override public void onBackPressed() { backCount++; }
    }

    private static void drafts() {
        var player = new EndTeleportDraft.Value("minecraft:overworld", 8, 65, -3, 540);
        var other = new EndTeleportDraft.Value("minecraft:the_end", 2, 100, 7, -365);
        var defaults = new EndTeleportDraft();
        var local = new EndTeleportDraft();
        defaults.load(null, player);
        local.load(other, player);
        check(!defaults.dirty() && defaults.value().isEmpty(), "unset defaults");
        local.fill(player);
        check(local.canSave() && local.yaw() == -180 && !defaults.dirty(), "fill draft only");
        local.baseline(other);
        check(local.value().orElseThrow().equals(player) && local.dirty(), "refresh keeps local input");
        local.coordinates("8", "1.5", "-3");
        check(!local.canSave() && local.dirty(), "invalid input stays editable");
        local.fill(other);
        check(!local.dirty() && local.yaw() == -5, "restore baseline");
        check(!MapNameValidation.rename(" north ", "北港", Stream.of("North")).valid(), "case conflict");
        check(MapNameValidation.validate("港".repeat(33) + "A").valid(), "100 UTF-8 bytes");
        check(!MapNameValidation.validate("港".repeat(34)).valid(), "102 UTF-8 bytes");
    }

    private static void requestWire() {
        UUID session = UUID.randomUUID(), generation = UUID.randomUUID(), task = UUID.randomUUID();
        RoomId room = RoomId.of("teamdeathmatch", "北港");
        var point = new MapAdminData.EndPoint("minecraft:overworld", new BlockPos(8, 65, -3), -90, 0);
        var requests = List.of(
                MapAdminRequestPacket.list(session, 1, 32, 2026),
                MapAdminRequestPacket.detail(session, 2, room),
                MapAdminRequestPacket.rename(session, 3, room, "r1", "南港"),
                MapAdminRequestPacket.delete(session, 4, room, "r1", generation),
                MapAdminRequestPacket.forceEnd(session, 5, room, generation),
                MapAdminRequestPacket.endStatus(session, 6, room, generation),
                MapAdminRequestPacket.teleport(DEFAULTS, session, 7, null, "", null),
                MapAdminRequestPacket.teleport(END_POINT_DETAIL, session, 8, room, "", null),
                MapAdminRequestPacket.teleport(CURRENT_POSITION, session, 9, room, "", null),
                MapAdminRequestPacket.teleport(SAVE_DEFAULTS, session, 10, null, "d1", point),
                MapAdminRequestPacket.teleport(SAVE_END_POINT, session, 11, room, "r1", point),
                MapAdminRequestPacket.deletionControl(DELETE_STATUS, session, 12, room, task, ""),
                MapAdminRequestPacket.deletionControl(DELETE_RETRY, session, 13, room, task, "r1"),
                MapAdminRequestPacket.deletionControl(DELETE_CANCEL, session, 14, room, task, "r1"));
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int i = 0; i < requests.size(); i++) {
                var request = requests.get(i);
                check(request.operation().ordinal() == i, "stable operation number " + request.operation());
                request.encode(buf);
            }
            int bytes = buf.readableBytes();
            for (var request : requests)
                check(request.equals(MapAdminRequestPacket.decode(buf)), "round trip " + request.operation());
            check(!buf.isReadable(), "request stream exhausted");
            System.out.println("Headless map admin baseline: " + requests.size() + " requests, " + bytes + " payload bytes");
        } finally {
            buf.release();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
