package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.mixin.accessor.GuiMessageAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Keep the vanilla packet and timer lifecycle, and take over only COD Pattern's own translated notices. */
@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MatchNoticeOverlay {
    private MatchNoticeOverlay() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void render(RenderGuiOverlayEvent.Pre event) {
        var id = event.getOverlay().id();
        boolean title = VanillaGuiOverlay.TITLE_TEXT.id().equals(id);
        if (!title && !VanillaGuiOverlay.RECORD_OVERLAY.id().equals(id)) return;
        Minecraft client = Minecraft.getInstance();
        if (client.options.hideGui || !(client.gui instanceof ForgeGui gui)) return;
        var state = (GuiMessageAccessor) gui;
        GuiGraphics graphics = event.getGuiGraphics();
        int width = event.getWindow().getGuiScaledWidth(), height = event.getWindow().getGuiScaledHeight();
        float partial = event.getPartialTick();
        if (title) {
            Component heading = state.codpattern$title(), subtitle = state.codpattern$subtitle();
            int remaining = state.codpattern$titleTicks();
            if (remaining <= 0 || !isMatchTitle(key(heading), subtitle == null ? null : key(subtitle))) return;
            int alpha = titleAlpha(remaining, partial, state.codpattern$fadeIn(), state.codpattern$stay(),
                    state.codpattern$fadeOut());
            if (alpha > 8) {
                line(graphics, client.font, heading, width / 2f, height / 2f, 4, -10, alpha, 0);
                if (subtitle != null) line(graphics, client.font, subtitle, width / 2f, height / 2f, 2, 5, alpha, 0);
            }
        } else {
            Component message = state.codpattern$actionBar();
            int remaining = state.codpattern$actionBarTicks();
            if (remaining <= 0 || !isActionBar(key(message))) return;
            int alpha = actionBarAlpha(remaining, partial);
            if (alpha > 8) {
                int baseline = height - Math.max(68, Math.max(gui.leftHeight, gui.rightHeight) + 9);
                line(graphics, client.font, message, width / 2f, baseline, 1, -4, alpha,
                        client.options.getBackgroundColor(0f));
            }
        }
        // A canceled Forge overlay does not fire its Post event.
        event.setCanceled(true);
        UiCanvas.flush();
    }

    private static String key(Component message) {
        return message != null && message.getContents() instanceof TranslatableContents text ? text.getKey() : "";
    }

    static boolean isMatchTitle(String heading, String subtitle) {
        return switch (heading) {
            case "mode.codpattern.frontline" ->
                    subtitle == null || subtitle.equals("hud.codpattern.tdm.intro.frontline.objective");
            case "mode.codpattern.teamdeathmatch" ->
                    subtitle == null || subtitle.equals("hud.codpattern.tdm.intro.teamdeathmatch.objective");
            default -> false;
        };
    }

    static boolean isActionBar(String key) {
        return key.equals("message.codpattern.backpack.selected")
                || key.equals("message.codpattern.backpack.invalid_id")
                || key.equals("message.codpattern.weapon_update.error.throwables_disabled")
                || key.equals("message.codpattern.weapon_update.error.throwables_unavailable")
                || key.equals("hud.codpattern.tdm.actionbar.countdown")
                || key.startsWith("screen.codpattern.deploy.");
    }

    static int actionBarAlpha(int remaining, float partial) {
        return Mth.clamp((int) ((remaining - partial) * 255 / 20), 0, 255);
    }

    static int titleAlpha(int remaining, float partial, int in, int hold, int out) {
        float ticks = remaining - partial;
        if (remaining <= 0) return 0;
        if (remaining <= out) return Mth.clamp((int) (ticks * 255 / out), 0, 255);
        if (remaining > out + hold && in > 0) {
            return Mth.clamp((int) ((in + hold + out - ticks) * 255 / in), 0, 255);
        }
        return 255;
    }

    private static void line(GuiGraphics graphics, Font font, Component text, float x, float y,
                             int scale, int offset, int alpha, int background) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x, y, 0);
            pose.scale(scale, scale, 1);
            int w = font.width(text), left = -w / 2;
            int color = alpha << 24 | 0xFFFFFF;
            var ui = UiCanvas.of(graphics);
            if (background != 0) {
                ui.fill(left - 2, offset - 2, left + w + 2, offset + font.lineHeight + 2,
                        FastColor.ARGB32.multiply(background, color));
            }
            ui.drawString(font, text, left, offset, color, true);
        } finally {
            pose.popPose();
        }
    }
}
