package com.cdp.codpattern.client.gui.overlay;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class TdmHudOverlayStaticContractCompatTest {
    private static final Path OVERLAY = Path.of("src/main/java/com/cdp/codpattern/client/gui/overlay/TdmHudOverlay.java");

    private TdmHudOverlayStaticContractCompatTest() {
    }

    public static void main(String[] args) throws IOException {
        String overlay = Files.readString(OVERLAY);

        requireContains(overlay, "BuiltInGameModes.isTeamMatchRoom(ClientTdmState.roomContextName())",
                "TDM overlay room gate must include frontline as well as teamdeathmatch");
        requireContains(overlay, "if (!hasCurrentTdmRoomContext())",
                "TDM overlay should stay gated to TDM-family rooms");
        requireContains(overlay, "return isMatchHudPhase(ClientTdmState.currentPhase());",
                "TDM vanilla HUD replacement must still follow match HUD phases");

        checkNotices();
        System.out.println("PASS TDM HUD overlay static contract compat");
    }

    private static void checkNotices() {
        for (String mode : new String[]{"frontline", "teamdeathmatch"}) {
            String title = "mode.codpattern." + mode;
            if (!MatchNoticeOverlay.isMatchTitle(title, "hud.codpattern.tdm.intro." + mode + ".objective")
                    || !MatchNoticeOverlay.isMatchTitle(title, null)
                    || MatchNoticeOverlay.isMatchTitle(title, "example.other_server.subtitle")
                    || MatchNoticeOverlay.isMatchTitle(title, "")) {
                throw new AssertionError("Only take over the built-in title and its own subtitle");
            }
        }
        if (MatchNoticeOverlay.isMatchTitle("example.title", null)
                || MatchNoticeOverlay.isActionBar("record.nowPlaying")
                || !MatchNoticeOverlay.isActionBar("message.codpattern.backpack.selected")
                || !MatchNoticeOverlay.isActionBar("message.codpattern.backpack.invalid_id")) {
            throw new AssertionError("Unexpected title or action bar ownership");
        }
        if (MatchNoticeOverlay.titleAlpha(62, 0, 4, 42, 16) != 0
                || MatchNoticeOverlay.titleAlpha(60, 0, 4, 42, 16) != 127
                || MatchNoticeOverlay.titleAlpha(58, .5f, 4, 42, 16) != 255
                || MatchNoticeOverlay.titleAlpha(8, .5f, 4, 42, 16) != 119
                || MatchNoticeOverlay.titleAlpha(0, 0, 0, 42, 0) != 0
                || MatchNoticeOverlay.actionBarAlpha(50, .5f) != 255
                || MatchNoticeOverlay.actionBarAlpha(10, 0) != 127) {
            throw new AssertionError("Server title timing and 20-tick action bar fade must be preserved");
        }
    }

    private static void requireContains(String text, String expected, String message) {
        if (!text.contains(expected)) {
            throw new AssertionError(message + ": missing `" + expected + "`");
        }
    }
}
