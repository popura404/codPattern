package com.cdp.codpattern.client.gui.screen.match;

import java.util.List;

final class RoomActionMotionTest {
    static void run() {
        var motion = new RoomActionMotion();
        motion.update(1000, false, false);
        require(motion.appearance() == 0 && motion.fill() == 0, "ordinary row has no action");
        motion.update(2000, true, true);
        require(motion.appearance() > 0 && motion.appearance() < 1, "fast click target is already visible");
        motion.update(2060, true, true);
        float partial = motion.fill();
        require(partial > 0 && partial < 1, "hover fill in progress");
        motion.update(2060, true, false);
        require(motion.fill() == partial, "changing direction keeps the current fraction");
        motion.update(2090, true, false);
        require(motion.fill() < partial, "pointer departure reverses fill");
        motion.press(2090);
        require(motion.pressDepth(2090) == 1 && motion.pressDepth(2180) == 0, "short click feedback");
        motion.update(2300, true, true);
        motion.update(2600, true, true);
        require(motion.fill() == 1 && motion.appearance() == 1, "hover settles");
        motion.update(2601, false, false);
        require(motion.fill() == 0 && motion.appearance() == 0, "disabled controls lose highlighting");
        require(RoomActionMotion.progressWidth(37, -1) == 0
                && RoomActionMotion.progressWidth(37, .5f) == 19
                && RoomActionMotion.progressWidth(37, 1.1f) == 37, "clamped countdown, no fill before ready");
        require(RoomActionMotion.usesDarkInk(0xFF86EDB2) && !RoomActionMotion.usesDarkInk(0xFF1C2629),
                "contrasting labels");
        var hit = new ModeRoomListRenderer.ActionHitbox("a", ModeRoomListRenderer.ActionType.JOIN, 3, 10, 37, 5, true);
        var leave = new ModeRoomListRenderer.ActionHitbox("a", ModeRoomListRenderer.ActionType.LEAVE, 3, 10, 37, 5, true);
        var change = new ModeRoomListRenderer.ActionHitbox("b", ModeRoomListRenderer.ActionType.SWITCH, 3, 10, 37, 5, true);
        require(hit.appliesTo(null) && !hit.appliesTo("a") && !hit.appliesTo("b")
                && leave.appliesTo("a") && !leave.appliesTo("b") && !leave.appliesTo(null)
                && change.appliesTo("a") && !change.appliesTo("b") && !change.appliesTo(null),
                "drop stale action hits when membership changes between frames");
        var row = new ModeRoomListRenderer.RoomHitbox("a", 0, 0, 42, 15);
        var result = new ModeRoomListRenderer.RenderResult(List.of("a"), List.of(row), List.of(hit), 0, 0);
        require(result.actionAt(3, 10) == hit && result.actionAt(39, 14) == hit
                && result.actionAt(40, 14) == null && result.actionAt(3, 15) == null
                && result.actionAt(3, 9) == null, "only visible clipped action area is clickable");
        var front = new ModeRoomListRenderer.RoomHitbox("b", 0, 12, 42, 16);
        var overlap = new ModeRoomListRenderer.RenderResult(List.of("b", "a"), List.of(row, front), List.of(hit), 0, 0);
        require(overlap.actionAt(3, 11) == hit && overlap.actionAt(3, 12) == null
                && "b".equals(overlap.roomAt(3, 12)), "no click-through while rows trade places");
        var reorder = new RoomListReorder();
        reorder.begin(List.of("a", "b", "c"), "b", 10, 40, 70, 100);
        require(reorder.advance(100, 0) && reorder.position("b", 0) == 30
                && reorder.position("a", 40) == -10 && reorder.position("c", 80) == 80,
                "promotion uses previous visible positions relative to the viewport");
        require(reorder.advance(180, 0) && reorder.position("b", 0) > 0 && reorder.position("b", 0) < 30
                && !reorder.advance(360, 0), "promotion reaches the top in 260 ms");
        reorder.begin(List.of("a", "b", "c"), "c", 40, 40, 70, 500);
        require(reorder.advance(500, 0) && reorder.position("c", 0) == 40 && reorder.position("b", 80) == 80,
                "only the newly joined room slides when switching pages");
        require(!reorder.advance(550, 1) && !reorder.advance(560, 0), "scrolling takes priority over motion");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
