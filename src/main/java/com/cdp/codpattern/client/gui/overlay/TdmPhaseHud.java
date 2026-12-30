package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.client.ClientTdmState;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.Locale;

/** Opening and camera overlays for the two built-in team modes. */
final class TdmPhaseHud {
    private static final String KEY = "hud.codpattern.tdm.";
    private static final int INK = 0xfff4f6ef;
    private static final int SUBTLE = 0xffe2e8df;
    private static final int MINT = 0xffb4dfcd;
    private static final int CLAY = 0xffecab89;

    private TdmPhaseHud() {}

    static void deploy(GuiGraphics g, Font font, int w, int h, String map, String mode, String team) {
        float unit = GuiTextHelper.referenceScale();
        float basis = Math.min(w, h * 2.1f);
        float context = Math.max(8 * unit, basis * .0112f);
        float small = Math.max(7 * unit, basis * .0087f);
        float title = Math.max(13 * unit, basis * .025f);
        float number = Math.max(20 * unit, basis * .0415f);
        float width = Math.min(w * .94f, Math.max(185 * unit, basis * .35f));
        float left = (w - width) / 2, right = left + width;
        float base = h * .92f;
        float labelY = base - number - 1.4f * small;

        UiCanvas.of(g).fillGradient(0, Math.round(h * .61f), w, h, 0x001c2927, 0x7a1c2927);
        text(g, font, map, w * .97f, h * .05f, context, w * .48f, 1, INK);
        text(g, font, mode, w * .97f, h * .05f + context * 1.4f, small, w * .48f, 1, SUBTLE);
        if (!team.isBlank()) {
            int y = Math.round(labelY + small * .4f);
            int dash = Math.max(8, Math.round(basis * .014f));
            UiCanvas.of(g).fill(Math.round(left), y, Math.round(left) + dash, y + Math.max(1, Math.round(basis * .002f)), MINT);
            text(g, font, team, left + dash + small * .6f, labelY, small, width * .72f, 0, INK);
        }
        text(g, font, I18n.get(KEY + "deploy"), left, base - title, title, width * .59f, 0, INK);
        seconds(g, font, countdown(), right, base, number, small, width * .39f);
    }

    static void warmup(GuiGraphics g, Font font, int w, int h, String map) {
        float unit = GuiTextHelper.referenceScale();
        float basis = Math.min(w, h * 2.1f);
        float number = Math.max(29 * unit, basis * .071f);
        float name = Math.max(8 * unit, basis * .011f);
        float gap = Math.max(4 * unit, basis * .0065f);
        float top = h * .49f - (number + name + gap * 2.5f) * .5f;
        float center = w * .5f;

        text(g, font, countdown(), center, top, number, w * .4f, .5f, INK);
        text(g, font, map, center, top + number + gap, name, w * .55f, .5f, INK);
        int width = Math.max(1, Math.round(Math.max(42 * unit, basis * .091f)));
        int x = (w - width) / 2;
        int y = Math.round(top + number + name + gap * 2.5f);
        int bottom = y + Math.max(1, Math.round(basis * .0022f));
        float fraction = Mth.clamp(ClientTdmState.remainingTimeTicks() / (float) MatchOpeningTiming.afterTeleportTicks(), 0, 1);
        UiCanvas.of(g).fill(x, y, x + width, bottom, 0xff454b43);
        UiCanvas.of(g).fill(x, y, x + Math.round(width * fraction), bottom, 0xffefc987);
    }

    static void death(GuiGraphics g, Font font, int w, int h, String killer, String team) {
        UiCanvas.of(g).fillGradient(0, Math.round(h * .64f), w, h, 0x00271f1d, 0x2e271f1d);
        String label = I18n.get(KEY + "death.attacker") + (team.isBlank() ? "" : " · " + team);
        cameraPanel(g, font, w, h, label, killer, "");
    }

    static void spectate(GuiGraphics g, Font font, int w, int h, String target, String team) {
        float label = Math.max(8 * GuiTextHelper.referenceScale(), Math.min(w, h * 2.1f) * .0086f);
        text(g, font, I18n.get(KEY + "spectator.title"), w * .5f, h * .047f, label, w * .8f, .5f, INK);
        var options = Minecraft.getInstance().options;
        boolean free = target.isBlank();
        String key = (free ? options.keyAttack : options.keyShift).getTranslatedKeyMessage().getString();
        String hint = I18n.get(KEY + (free ? "spectator.follow" : "spectator.leave"), key);
        cameraPanel(g, font, w, h, team, free ? I18n.get(KEY + "spectator.free") : target, hint);
    }

    private static void cameraPanel(GuiGraphics g, Font font, int w, int h, String label, String player, String hint) {
        boolean observing = !hint.isEmpty();
        float unit = GuiTextHelper.referenceScale();
        float basis = Math.min(w, h * 2.1f);
        float small = Math.max(7 * unit, basis * .0091f);
        float name = Math.max(13 * unit, basis * .0218f);
        float gap = Math.max(2 * unit, basis * .0032f);
        int pad = Math.max(2, Math.round(Math.max(5 * unit, basis * .0075f)));
        int width = Math.min(Math.round(w * .94f), Math.round(Math.max(186 * unit, basis * .34f)));
        int height = Math.round(small + gap + name) + pad * 2;
        int x = (w - width) / 2;
        int y = Math.round(observing ? h * .94f - height : h * .68f - height * .5f);
        int split = Math.round(width * .7f);
        g.pose().pushPose();
        g.pose().translate(x, y + height, 0);
        g.pose().mulPose(Axis.ZN.rotationDegrees(90));
        UiCanvas.of(g).fillGradient(0, 0, height, split, 0xbf1d2827, 0xa1262f2e);
        UiCanvas.of(g).fillGradient(0, split, height, width, 0xa1262f2e, 0x3d242d2c);
        g.pose().popPose();
        UiCanvas.of(g).fill(x, y, x + Math.max(1, Math.round(basis * .003f)), y + height, observing ? MINT : CLAY);

        float left = x + pad * 1.65f, right = x + width - pad * 1.65f;
        float rightWidth = (right - left) * (observing ? .45f : .33f);
        float leftWidth = right - left - rightWidth - pad;
        float middle = y + height * .5f;
        text(g, font, label, left, y + pad, small, leftWidth, 0, SUBTLE);
        text(g, font, player, left, label.isBlank() ? middle - name / 2 : y + pad + small + gap,
                name, leftWidth, 0, INK);
        if (observing) {
            text(g, font, hint, right, middle - small / 2, small, rightWidth, 1, INK);
        } else {
            text(g, font, I18n.get(KEY + "death.reviving"), right, y + pad, small, rightWidth, 1, SUBTLE);
            String time = String.format(Locale.ROOT, "%.1f", Math.max(0, ClientTdmState.deathCamTicks()) / 20f);
            seconds(g, font, time, right, y + height - pad, name * .8f, small, rightWidth);
        }
    }

    private static String countdown() {
        int seconds = Math.max(0, (ClientTdmState.remainingTimeTicks() + 19) / 20);
        return seconds < 10 ? "0" + seconds : Integer.toString(seconds);
    }

    private static void seconds(GuiGraphics g, Font font, String value, float x, float base, float height,
                                float small, float maxWidth) {
        String unit = I18n.get(KEY + "seconds");
        float space = (font.width(unit) / (float) font.lineHeight + .5f) * small;
        text(g, font, value, x - space, base - height, height, maxWidth - space, 1, INK);
        text(g, font, unit, x, base - small, small, space, 1, SUBTLE);
    }

    private static void text(GuiGraphics g, Font font, String value, float x, float y, float height, float maxWidth,
                             float anchor, int color) {
        if (value.isBlank() || maxWidth <= 0) return;
        float scale = height / font.lineHeight;
        String fitted = GuiTextHelper.ellipsize(font, value, (int) (maxWidth / scale));
        GuiTextHelper.drawScaledString(g, font, Component.literal(fitted).getVisualOrderText(),
                x - font.width(fitted) * scale * anchor, y, scale, color, true);
    }
}
