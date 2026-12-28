package com.cdp.codpattern.client.extension;

import com.cdp.codpattern.client.extension.HudLayout.Bounds;
import net.minecraft.resources.ResourceLocation;

import java.util.concurrent.atomic.AtomicBoolean;

/** Geometry and frame lifetime only. Does not launch Minecraft or stand in for rendered GUI tests. */
public final class HudLayoutTest {
    private static int assertions;
    private static final ResourceLocation PANEL = ResourceLocation.fromNamespaceAndPath("fixture", "wave");

    public static void main(String[] args) {
        for (int scale : new int[]{2, 3}) checkScreen(1920 / scale, 1080 / scale);
        checkScreen(320, 180);
        var session = new Object();
        check(HudLayout.sameFrame(session, session, 640, 360, 3, 640, 360, 3, false), "live");
        check(!HudLayout.sameFrame(session, null, 640, 360, 3, 640, 360, 3, false), "left room");
        check(!HudLayout.sameFrame(session, new Object(), 640, 360, 3, 640, 360, 3, false), "same-name rejoin");
        check(!HudLayout.sameFrame(session, session, 640, 360, 3, 640, 360, 3, true), "F1");
        check(!HudLayout.sameFrame(session, session, 640, 360, 3, 640, 360, 2, false), "scale");
        check(!HudLayout.sameFrame(session, session, 640, 360, 3, 640, 355, 3, false), "resize");
        check(HudLayout.current().isEmpty(), "no in-game frame");
        System.out.println("PASS HUD layout (" + assertions + " assertions)");
    }

    private static void checkScreen(int width, int height) {
        var live = new AtomicBoolean(true);
        var frame = new HudLayout(width, height, live::get);
        check(frame.minimap().isEmpty() && frame.chat().isEmpty() && frame.notifications().isEmpty(), "no requests");
        int y = height - 40;
        check(frame.chatBounds(0, y, 320, 1, 9, 0, false) == null, "no visible chat");
        var line = frame.chatBounds(0, y, 320, 1, 9, 1, false);
        check(line.equals(new Bounds(0, y - 10, Math.min(width, 332), y + 1)), "one line");
        var shifted = frame.chatBounds(3, y - 5, 120, .5, 10, 2, true);
        check(shifted.equals(new Bounds(3, y - 21, 135, y - 4)), "chat scaling, offset and queue");
        var tall = frame.chatBounds(0, y, width, 1, 16, 64, false);
        check(tall.top() == 0 && tall.right() == width, "focused chat clipping");
        frame.includeToast(2, 1, 160);
        frame.includeToast(0, 2, 208);
        var toast = frame.notifications().orElseThrow();
        check(toast.equals(new Bounds(width - 208, 0, width, 96)), "variable toast sizes");
        check(!toast.intersects(new Bounds(0, 0, toast.left(), 20)), "touching edge");
        check(toast.intersects(new Bounds(width - 20, 4, width, 16)), "wave overlap");
        check(frame.reserve(PANEL, new Bounds(-3, -3, 20, 30)), "publish");
        var snapshot = frame.reservations();
        check(snapshot.get(PANEL).equals(new Bounds(0, 0, 20, 30)), "clip");
        check(frame.reserve(PANEL, line) && frame.reservations().size() == 1, "replace");
        check(!snapshot.get(PANEL).equals(line), "snapshot");
        try {
            snapshot.clear();
            throw new AssertionError("mutable snapshot");
        } catch (UnsupportedOperationException expected) {
            check(frame.reservations().size() == 1, "detached snapshot");
        }
        check(!frame.reserve(PANEL, new Bounds(-100, 1, 0, 3)) && frame.reservations().isEmpty(), "off-screen");
        frame.reserve(PANEL, toast);
        live.set(false);
        check(frame.reservations().isEmpty() && frame.notifications().isEmpty(), "expired");
        live.set(true);
        check(!frame.reserve(PANEL, line), "expired handle cannot revive");
        check(new HudLayout(width, height, live::get).reservations().isEmpty(), "new frame");
    }

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        assertions++;
    }
}
