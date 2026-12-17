package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.app.tdm.model.TdmScoreGoal;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.client.ClientTdmState;
import com.cdp.codpattern.client.TdmCombatMarkerTracker;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.minimap.MinimapClient;
import com.cdp.codpattern.client.state.KillFeedEntry;
import com.cdp.codpattern.client.state.TeamStandings;
import com.cdp.codpattern.client.state.TdmSettlementState;
import com.cdp.codpattern.compat.tacz.client.TaczClientApi;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class TdmHudOverlay implements IGuiOverlay {

    private static final int COMBAT_MARKER_SCREEN_MARGIN = 24;
    private static final int INVINCIBILITY_MARKER_SIZE = 8;
    private static final int INVINCIBILITY_MARKER_COLOR = 0xFFF6F6F6;
    private static final int INVINCIBILITY_MARKER_OUTLINE = 0xFFBFC7D0;
    private static final int KILL_FEED_ICON_BASE_SIZE = 14;
    private static final int KILL_FEED_TEXTURE_BASE_WIDTH = 28;
    private static final int KILL_FEED_TEXTURE_BASE_HEIGHT = 8;
    private static final int KILL_FEED_FALLBACK_BASE_WIDTH = 22;
    private static final int KILL_FEED_FALLBACK_BASE_HEIGHT = 9;
    private static final int KILL_FEED_MIN_ROW_HEIGHT = 14;
    private static final int HUD_MARGIN = 8;
    private static final int SCORE_ROW_HEIGHT = 19;
    private static final int SCORE_FOOTER_HEIGHT = 20;
    private static final int SCORE_TRACK_WIDTH = 68;
    private static final int KILL_FEED_START_OFFSET = 9;
    private static final int KILL_FEED_ROW_GAP = 1;
    private static final int KILL_FEED_BACKGROUND_LEFT_PADDING = 4;
    private static final int KILL_FEED_BACKGROUND_VERTICAL_PADDING = 1;
    private static final int KILL_FEED_TEXT_GAP = 5;
    private static final double INVINCIBILITY_MARKER_HEAD_OFFSET = 0.92D;
    private static final int COUNTDOWN_ACTION_BAR_Y_OFFSET = 68;
    private static final int WARMUP_MAP_MARGIN_LEFT = 20;
    private static final int WARMUP_MAP_INFO_BOTTOM_OFFSET = 62;
    private static final int WARMUP_MAP_INFO_LINE_GAP = 28;
    private static final float WARMUP_MAP_NAME_SCALE = 2.0f;
    public static final TdmHudOverlay INSTANCE = new TdmHudOverlay();
    private final TdmEquipmentHud equipment = new TdmEquipmentHud();
    private final Map<String, ScoreTrack> scoreTracks = new HashMap<>();
    private String scoreRoom = "";
    private long scorePageStart;

    private static final class ScoreTrack {
        private final ResourceLocation icon;
        private float from, target;
        private long changedAt, lastFrame;

        ScoreTrack(String gameType, String team) {
            icon = TeamRegistry.icon(gameType, team).orElse(null);
        }

        float update(float progress, long now) {
            if (lastFrame == 0 || now - lastFrame > 500 || progress < target) {
                from = target = progress;
                changedAt = 0;
            } else if (progress != target) {
                from = value(now);
                target = progress;
                changedAt = now;
            }
            lastFrame = now;
            return value(now);
        }

        float pulse(long now) {
            return 1 - Mth.clamp((now - changedAt) / 210f, 0, 1);
        }

        private float value(long now) {
            float remaining = pulse(now);
            return target + (from - target) * remaining * remaining;
        }
    }

    private record ScreenProjection(int x, int y, double depth) {
    }

    private record KillFeedRowLayout(int killerMaxWidth, int centerWidth, int victimMaxWidth, int firstGap, int secondGap) {
    }

    private record RoomDisplayInfo(String gameType, String mapName) {
    }

    public static boolean shouldReplaceVanillaPlayerHud() {
        if (!hasCurrentTdmRoomContext()) {
            return false;
        }
        if (ClientTdmState.isDead()) {
            return true;
        }
        return isMatchHudPhase(ClientTdmState.currentPhase());
    }

    public static boolean isShowingSettlement() {
        return ClientMatchState.settlement() != null;
    }

    private static boolean hasCurrentTdmRoomContext() {
        try {
            return ClientTdmState.hasRoomContext() && BuiltInGameModes.isTeamMatchRoom(ClientTdmState.roomContextName());
        } catch (ExceptionInInitializerError | NoClassDefFoundError ignored) {
            return false;
        }
    }

    public void renderSharedPlayerScreenEffects(GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight) {
        PlayerScreenEffects.render(graphics, partialTick, screenWidth, screenHeight, true);
    }

    public void renderSharedPlayerStatusHud(GuiGraphics graphics, Font font, int screenWidth, int screenHeight,
            String statusLabel, int statusColor) {
        LocalPlayerStatusHud.render(graphics, font, screenWidth, screenHeight, statusLabel, statusColor);
    }

    @Override
    public void render(ForgeGui gui, GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight) {
        if (!shouldRenderHud()) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;
        TdmSettlementState settlement = ClientMatchState.settlement();
        if (settlement != null) {
            UUID localId = minecraft.player == null ? null : minecraft.player.getUUID();
            TdmSettlementRenderer.render(graphics, font, screenWidth, screenHeight,
                    settlement.elapsedSeconds(System.nanoTime(), minecraft.isPaused()),
                    settlement.standings(), settlement.teamOf(localId), localId,
                    settlement.rosters(), resolveModeName(resolveRoomDisplayInfo().gameType()), true,
                    settlement.winningTeam());
            return;
        }
        renderCountdownOverlay(graphics, font, screenWidth, screenHeight);
        if (ClientTdmState.isBlackoutActive()) {
            return;
        }
        PlayerScreenEffects.render(graphics, partialTick, screenWidth, screenHeight, shouldReplaceVanillaPlayerHud());
        if (isLocalCombatant(minecraft.player)) {
            String teamName = resolveLocalTeamName(minecraft.player);
            renderLeftScorePanel(graphics, font, screenWidth, screenHeight, teamName);
            equipment.render(graphics, font, screenWidth, screenHeight, minecraft.player,
                    teamNameLabel(teamName), teamAccent(teamName));
            renderCombatMarkers(graphics, partialTick, screenWidth, screenHeight);
        }
        renderDeathCamPanel(graphics, font, screenWidth, screenHeight);
    }

    private static boolean isMatchHudPhase(String phase) {
        return "COUNTDOWN".equals(phase)
                || "WARMUP".equals(phase)
                || "PLAYING".equals(phase)
                || "ENDED".equals(phase);
    }

    private static boolean isLocalCombatant(LocalPlayer player) {
        return "PLAYING".equals(ClientTdmState.currentPhase()) && !ClientTdmState.isDead()
                && player != null && !player.isSpectator();
    }

    public static boolean shouldReplaceTaczGunHud() {
        if (!shouldReplaceVanillaPlayerHud()) return false;
        LocalPlayer player = Minecraft.getInstance().player;
        return ClientTdmState.isBlackoutActive() || !isLocalCombatant(player)
                || TaczClientApi.supportsWeaponCard(player.getMainHandItem());
    }

    private boolean shouldRenderHud() {
        if (!hasCurrentTdmRoomContext()) {
            return false;
        }
        if (ClientTdmState.isDead() || ClientTdmState.isBlackoutActive()) {
            return true;
        }
        return isMatchHudPhase(ClientTdmState.currentPhase());
    }

    private void renderCountdownOverlay(GuiGraphics graphics, Font font, int screenWidth, int screenHeight) {
        String phase = ClientTdmState.currentPhase();
        if (!"COUNTDOWN".equals(phase) && !"WARMUP".equals(phase)) {
            return;
        }

        int blackoutAlpha = clamp((int) (ClientTdmState.getBlackoutAlpha() * 255.0f), 0, 255);
        if (blackoutAlpha > 0) {
            graphics.fill(0, 0, screenWidth, screenHeight, blackoutAlpha << 24);
        }

        // External modes also invoke this method. Only the two built-in team modes opt into the new opening.
        if (hasCurrentTdmRoomContext()) {
            RoomDisplayInfo info = resolveRoomDisplayInfo();
            if ("COUNTDOWN".equals(phase)) {
                LocalPlayer player = Minecraft.getInstance().player;
                String team = player == null ? "" : resolveLocalTeamName(player);
                TdmPhaseHud.deploy(graphics, font, screenWidth, screenHeight, info.mapName(),
                        resolveModeName(info.gameType()), team.isBlank() ? "" : teamNameLabel(team));
            } else {
                TdmPhaseHud.warmup(graphics, font, screenWidth, screenHeight, info.mapName());
            }
            return;
        }

        if ("COUNTDOWN".equals(phase)) {
            renderActionbarCountdown(graphics, font, screenWidth, screenHeight);
            return;
        }

        renderWarmupCountdown(graphics, font, screenWidth, screenHeight);
        renderWarmupMapInfo(graphics, font, screenWidth, screenHeight);
    }

    private void renderActionbarCountdown(GuiGraphics graphics, Font font, int screenWidth, int screenHeight) {
        int secondsLeft = Math.max(1, (ClientTdmState.remainingTimeTicks() + 19) / 20);
        String message = Component.translatable("hud.codpattern.tdm.actionbar.countdown", secondsLeft).getString();
        if (message.isBlank()) {
            return;
        }

        int messageWidth = font.width(message);
        int centerX = screenWidth / 2;
        int y = screenHeight - COUNTDOWN_ACTION_BAR_Y_OFFSET;
        graphics.fill(
                centerX - messageWidth / 2 - 4,
                y - 4,
                centerX + messageWidth / 2 + 4,
                y + font.lineHeight + 4,
                0x55000000);
        graphics.drawString(font, message, centerX - messageWidth / 2, y, 0xFFFFFFFF, true);
    }

    private void renderWarmupCountdown(GuiGraphics graphics, Font font, int screenWidth, int screenHeight) {
        int secondsLeft = Math.max(1, (ClientTdmState.remainingTimeTicks() + 19) / 20);
        String text = String.valueOf(secondsLeft);
        float scale = 4.9f;
        int y = screenHeight / 2 - Math.round((font.lineHeight * scale) / 2.0f);

        graphics.pose().pushPose();
        graphics.pose().translate(screenWidth / 2.0f, y, 0.0f);
        graphics.pose().scale(scale, scale, 1.0f);
        graphics.drawString(font, text, -font.width(text) / 2, 0, 0xFFFFE28A, true);
        graphics.pose().popPose();
    }

    private void renderWarmupMapInfo(GuiGraphics graphics, Font font, int screenWidth, int screenHeight) {
        Minecraft minecraft = Minecraft.getInstance();
        int infoAlpha = clamp((int) (ClientTdmState.getBlackoutInfoAlpha() * 255.0f), 0, 255);
        if (infoAlpha <= 0) {
            return;
        }

        RoomDisplayInfo displayInfo = resolveRoomDisplayInfo();
        String worldTime = formatWorldTime(minecraft.level);
        int mapY = screenHeight - WARMUP_MAP_INFO_BOTTOM_OFFSET;

        renderWarmupScaledMapInfoLine(graphics, font, resolveModeName(displayInfo.gameType()), screenWidth,
                mapY - WARMUP_MAP_INFO_LINE_GAP, withAlpha(0xFFFFFFFF, infoAlpha));
        renderWarmupScaledMapInfoLine(graphics, font, displayInfo.mapName(), screenWidth, mapY,
                withAlpha(0xFFFFFFFF, infoAlpha));
        graphics.drawString(font, worldTime, WARMUP_MAP_MARGIN_LEFT, mapY + WARMUP_MAP_INFO_LINE_GAP,
                withAlpha(0xFFEAEAEA, infoAlpha), true);
    }

    private void renderWarmupScaledMapInfoLine(GuiGraphics graphics, Font font, String text, int screenWidth, int y,
            int color) {
        String fittedText = GuiTextHelper.ellipsize(
                font,
                text == null ? "" : text,
                Math.max(1, (int) ((screenWidth - WARMUP_MAP_MARGIN_LEFT - 20) / WARMUP_MAP_NAME_SCALE)));

        if (fittedText.isEmpty()) {
            return;
        }

        graphics.pose().pushPose();
        graphics.pose().translate(WARMUP_MAP_MARGIN_LEFT, y, 0.0f);
        graphics.pose().scale(WARMUP_MAP_NAME_SCALE, WARMUP_MAP_NAME_SCALE, 1.0f);
        graphics.drawString(font, fittedText, 0, 0, color, true);
        graphics.pose().popPose();
    }

    private RoomDisplayInfo resolveRoomDisplayInfo() {
        String roomContext = ClientTdmState.syncedMapName();
        if (roomContext == null || roomContext.isBlank()) {
            roomContext = ClientTdmState.roomContextName();
        }
        if (roomContext == null || roomContext.isBlank()) {
            return new RoomDisplayInfo("", "");
        }

        try {
            RoomId roomId = RoomId.decode(roomContext);
            return new RoomDisplayInfo(roomId.gameType(), roomId.mapName());
        } catch (IllegalArgumentException ignored) {
            return new RoomDisplayInfo("", roomContext);
        }
    }

    private String resolveModeName(String gameType) {
        String normalized = gameType == null ? "" : gameType.trim().toLowerCase(Locale.ROOT);
        if (normalized.isBlank()) {
            return "";
        }
        String displayNameKey = "tdm".equals(normalized)
                ? "mode.codpattern.teamdeathmatch"
                : GameModeRegistry.getOrDefault(normalized).displayNameKey();
        return Component.translatable(displayNameKey).getString();
    }

    private String formatWorldTime(Level level) {
        if (level == null) {
            return "--:--";
        }

        long dayTicks = Math.floorMod(level.getDayTime() + 6000L, 24000L);
        int hours = (int) (dayTicks / 1000L);
        int minutes = (int) ((dayTicks % 1000L) * 60L / 1000L);
        return String.format(Locale.ROOT, "%02d:%02d", hours, minutes);
    }

    private void renderLeftScorePanel(GuiGraphics graphics, Font font, int screenWidth, int screenHeight, String localTeam) {
        TeamStandings standings = ClientMatchState.teamStandings();
        if (!scoreRoom.equals(ClientTdmState.roomContextName())) {
            scoreRoom = ClientTdmState.roomContextName();
            scorePageStart = Util.getMillis();
            scoreTracks.clear();
        }
        scoreTracks.keySet().retainAll(standings.scores().keySet());
        int limit = ClientModeRuntimeState.snapshot(ClientTdmState.roomContextName())
                .map(TdmScoreGoal::limit).orElse(TdmScoreGoal.DEFAULT_LIMIT);
        int y = MinimapClient.visibleBounds(screenHeight).map(bounds -> bounds.bottom() + 4).orElse(HUD_MARGIN);
        // Use one transform for the scores, feed and icons so small windows still fit all three rows.
        float scale = Math.min(GuiTextHelper.referenceScale(), Math.min(screenWidth / 640f, screenHeight / 360f));
        if (scale <= 0) return;
        int bottom = (int) ((screenHeight * .8f - y) / scale);
        int feedStep = Math.max(KILL_FEED_MIN_ROW_HEIGHT, font.lineHeight)
                + 2 * KILL_FEED_BACKGROUND_VERTICAL_PADDING + KILL_FEED_ROW_GAP;
        int pageSize = Math.max(2, (bottom - SCORE_FOOTER_HEIGHT - KILL_FEED_START_OFFSET - 3 * feedStep)
                / SCORE_ROW_HEIGHT);
        int teamCount = standings.teams().size();
        int pages = Math.max(1, (teamCount + pageSize - 1) / pageSize);
        int page = Math.floorMod((Util.getMillis() - scorePageStart) / 4000L, pages);
        int first = page * pageSize;
        int panelHeight = SCORE_FOOTER_HEIGHT + Math.min(teamCount, pageSize) * SCORE_ROW_HEIGHT;
        graphics.pose().pushPose();
        graphics.pose().translate(HUD_MARGIN, y, 0);
        graphics.pose().scale(scale, scale, 1);
        drawFadingStrip(graphics, 0, 0, 135, panelHeight, 0xDF15211D);
        for (int index = first; index < Math.min(first + pageSize, teamCount); index++) {
            String team = standings.teams().get(index);
            renderScoreRow(graphics, font, 4 + (index - first) * SCORE_ROW_HEIGHT, team, standings.score(team), limit,
                    scoreTracks.computeIfAbsent(team, id -> new ScoreTrack(resolveRoomDisplayInfo().gameType(), id)));
        }

        String timer = formatTime(ClientTdmState.remainingTimeTicks());
        int timerY = panelHeight - 13;
        graphics.drawString(font, timer, 6, timerY, 0xFFFFFCED, true);
        int divider = 11 + font.width(timer);
        graphics.fill(divider, timerY, divider + 1, timerY + 9, 0x80E2E9DC);
        int lead = standings.lead(localTeam);
        String key = lead > 0 ? "leading" : lead < 0 ? "trailing" : "tied";
        Component status = teamCount < 2 || !standings.scores().containsKey(localTeam)
                ? Component.translatable("hud.codpattern.tdm.phase_short.playing")
                : Component.translatable("hud.codpattern.tdm.score." + key);
        graphics.drawString(font, status, divider + 6, timerY,
                lead > 0 ? 0xFFB9EAD3 : lead < 0 ? 0xFFFFA28B : 0xFFEEEADF, true);
        if (pages > 1) {
            graphics.drawString(font, (page + 1) + "/" + pages, divider + 12 + font.width(status), timerY,
                    0xFFC1D0CA, true);
        }
        int maxWidth = Math.min(200, (int) ((screenWidth / 2f - 2 * HUD_MARGIN) / scale));
        renderKillFeedAt(graphics, font, maxWidth, bottom, panelHeight);
        graphics.pose().popPose();
    }

    private void renderScoreRow(GuiGraphics graphics, Font font, int y, String team, int score, int limit, ScoreTrack track) {
        String value = Integer.toString(score);
        float scale = Math.min(1.75f, 28.0f / Math.max(1, font.width(value)));
        graphics.pose().pushPose();
        graphics.pose().translate(17 - font.width(value) * scale / 2, y + (16 - font.lineHeight * scale) / 2, 0);
        graphics.pose().scale(scale, scale, 1);
        graphics.drawString(font, value, 0, 0, 0xFFFFFCF1, true);
        graphics.pose().popPose();

        int x = 34;
        int iconSpace = track.icon == null ? 0 : 12;
        if (track.icon != null) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            graphics.blit(track.icon, x, y, 0f, 0f, 10, 10, 10, 10);
            RenderSystem.disableBlend();
        }
        String name = teamNameLabel(team);
        int labelWidth = SCORE_TRACK_WIDTH - iconSpace;
        if (font.width(name) > labelWidth) {
            name = TeamHudStyle.shortName(ClientMatchState.teamStandings(), team, name);
        }
        graphics.drawString(font, GuiTextHelper.ellipsize(font, name, labelWidth), x + iconSpace, y + 1,
                0xFFF4F3E7, true);
        int trackY = y + 12;
        graphics.fill(x, trackY, x + SCORE_TRACK_WIDTH, trackY + 2, 0x4AE6E6D8);
        long now = Util.getMillis();
        int width = Math.round(SCORE_TRACK_WIDTH * track.update(TdmScoreGoal.progress(score, limit), now));
        if (width > 0) {
            graphics.fill(x, trackY, x + width, trackY + 2, teamAccent(team));
            int flash = Math.round(track.pulse(now) * 115);
            if (flash > 0) graphics.fill(x, trackY, x + width, trackY + 2, withAlpha(0xFFFFFF, flash));
        }
    }

    private String resolveLocalTeamName(LocalPlayer player) {
        UUID playerId = player.getUUID();
        var vision = TdmCombatMarkerTracker.INSTANCE.snapshot();
        if (playerId.equals(vision.localPlayerId()) && vision.hasLocalTeam()) return vision.localTeam();
        for (Map.Entry<String, List<PlayerInfo>> entry : ClientTdmState.teamPlayersSnapshot().entrySet()) {
            for (PlayerInfo playerInfo : entry.getValue()) {
                if (playerInfo != null && playerId.equals(playerInfo.uuid())) {
                    return entry.getKey();
                }
            }
        }
        return "";
    }

    // Invoked by existing add-ons via a mixin accessor.
    private void renderKillFeed(GuiGraphics graphics, Font font, int maxWidth, int bottom) {
        renderKillFeedAt(graphics, font, maxWidth, bottom, SCORE_FOOTER_HEIGHT + 2 * SCORE_ROW_HEIGHT);
    }

    private void renderKillFeedAt(GuiGraphics graphics, Font font, int maxWidth, int bottom, int panelHeight) {
        List<KillFeedEntry> entries = ClientTdmState.killFeedSnapshot();
        if (entries.isEmpty()) return;

        int height = Math.max(KILL_FEED_MIN_ROW_HEIGHT, font.lineHeight);
        int step = height + KILL_FEED_BACKGROUND_VERTICAL_PADDING * 2 + KILL_FEED_ROW_GAP;
        int rowY = panelHeight + KILL_FEED_START_OFFSET;
        var roster = ClientTdmState.teamPlayersSnapshot();
        for (int i = 0; i < Math.min(3, entries.size()); i++, rowY += step) {
            if (rowY + height + KILL_FEED_BACKGROUND_VERTICAL_PADDING > bottom) break;
            renderKillFeedRow(graphics, font, KILL_FEED_BACKGROUND_LEFT_PADDING, rowY, maxWidth, height,
                    entries.get(i), roster);
        }
    }

    private void renderKillFeedRow(GuiGraphics graphics, Font font, int x, int y, int width, int contentHeight,
            KillFeedEntry entry, Map<String, List<PlayerInfo>> roster) {
        int alpha = clamp((int) (entry.alpha() * 255.0f), 0, 255);
        if (alpha <= 0) {
            return;
        }

        int textY = y + Math.max(0, (contentHeight - font.lineHeight) / 2);
        int killerColor = resolveKillFeedTeamColor(entry.killerName(), 0xFFF3F3F3, roster);
        int victimColor = resolveKillFeedTeamColor(entry.victimName(), 0xFFE7A5A5, roster);
        KillFeedRowLayout layout = measureKillFeedRow(font, entry, width);

        if (entry.blunder()) {
            String blunderText = Component.translatable("hud.codpattern.tdm.kill_feed.blunder").getString();
            String fittedKiller = GuiTextHelper.ellipsize(font, entry.killerName(), layout.killerMaxWidth());
            String fittedBlunder = GuiTextHelper.ellipsize(font, blunderText, layout.centerWidth());
            int killerWidth = font.width(fittedKiller);
            int blunderWidth = font.width(fittedBlunder);
            int gap = killerWidth > 0 && blunderWidth > 0 ? layout.firstGap() : 0;
            int rowWidth = killerWidth + gap + blunderWidth;
            if (rowWidth <= 0) {
                return;
            }

            drawKillFeedBackground(graphics, x, y, rowWidth, contentHeight, alpha);
            graphics.drawString(font, fittedKiller, x, textY, withAlpha(killerColor, alpha), true);
            graphics.drawString(font, fittedBlunder,
                    x + killerWidth + gap,
                    textY,
                    withAlpha(0xFFE39D63, alpha),
                    true);
            return;
        }

        String fittedKiller = GuiTextHelper.ellipsize(font, entry.killerName(), layout.killerMaxWidth());
        String fittedVictim = GuiTextHelper.ellipsize(font, entry.victimName(), layout.victimMaxWidth());
        int killerWidth = font.width(fittedKiller);
        int victimWidth = font.width(fittedVictim);
        int firstGap = killerWidth > 0 && layout.centerWidth() > 0 ? layout.firstGap() : 0;
        int secondGap = victimWidth > 0 && layout.centerWidth() > 0 ? layout.secondGap() : 0;
        int rowWidth = killerWidth + firstGap + layout.centerWidth() + secondGap + victimWidth;
        if (rowWidth <= 0) {
            return;
        }

        drawKillFeedBackground(graphics, x, y, rowWidth, contentHeight, alpha);
        int killerX = x;
        int iconX = killerX + killerWidth + firstGap;
        int victimX = iconX + layout.centerWidth() + secondGap;

        graphics.drawString(font, fittedKiller, killerX, textY, withAlpha(killerColor, alpha), true);
        renderKillFeedWeapon(graphics, font, iconX, y, layout.centerWidth(), contentHeight, entry.weaponStack(), alpha);
        graphics.drawString(font, fittedVictim, victimX, textY, withAlpha(victimColor, alpha), true);
    }

    private void renderKillFeedWeapon(GuiGraphics graphics, Font font, int x, int y, int width, int contentHeight,
            ItemStack weaponStack, int alpha) {
        if (weaponStack.isEmpty()) {
            String fallback = Component.translatable("hud.codpattern.tdm.kill_feed.fallback").getString();
            int top = y + (contentHeight - KILL_FEED_FALLBACK_BASE_HEIGHT) / 2;
            graphics.fill(x, top, x + width, top + KILL_FEED_FALLBACK_BASE_HEIGHT, withAlpha(0x6A3F38, alpha / 2));
            graphics.drawString(font, fallback, x + (width - font.width(fallback)) / 2,
                    y + (contentHeight - font.lineHeight) / 2, withAlpha(0xF6EDE6, alpha), false);
            return;
        }
        ResourceLocation texture = TaczClientApi.getGunHudTexture(weaponStack);
        if (texture == null) {
            graphics.pose().pushPose();
            graphics.pose().translate(x, y + (contentHeight - KILL_FEED_ICON_BASE_SIZE) / 2, 0);
            float scale = KILL_FEED_ICON_BASE_SIZE / 16f;
            graphics.pose().scale(scale, scale, 1);
            graphics.renderItem(weaponStack, 0, 0);
            graphics.pose().popPose();
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(1, 1, 1, alpha / 255f);
        try {
            graphics.blit(texture, x, y + (contentHeight - KILL_FEED_TEXTURE_BASE_HEIGHT) / 2,
                    0, 0, width, KILL_FEED_TEXTURE_BASE_HEIGHT, width, KILL_FEED_TEXTURE_BASE_HEIGHT);
        } finally {
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.disableBlend();
        }
    }

    private void drawKillFeedBackground(GuiGraphics graphics, int x, int y, int width, int height, int alpha) {
        int inset = KILL_FEED_BACKGROUND_LEFT_PADDING;
        int padding = KILL_FEED_BACKGROUND_VERTICAL_PADDING;
        drawFadingStrip(graphics, x - inset, y - padding, width + inset * 2, height + padding * 2,
                withAlpha(0x212C26, alpha / 2));
        graphics.fill(x - inset, y - padding, x - inset + 1, y + height + padding, withAlpha(0xA5D8C4, alpha / 2));
    }

    private void drawFadingStrip(GuiGraphics graphics, int x, int y, int width, int height, int color) {
        graphics.pose().pushPose();
        graphics.pose().translate(x, y + height, 0);
        graphics.pose().mulPose(Axis.ZN.rotationDegrees(90));
        graphics.fillGradient(0, 0, height, width, color, color & 0x00FFFFFF);
        graphics.pose().popPose();
    }

    private int teamAccent(String teamName) {
        return TeamHudStyle.accent(ClientMatchState.teamStandings(), teamName, 0xFFB8C5D4, false);
    }

    private String teamNameLabel(String teamName) {
        return TeamHudStyle.name(ClientMatchState.teamStandings(), teamName);
    }

    private void renderCombatMarkers(GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer localPlayer = minecraft.player;
        ClientLevel level = minecraft.level;
        if (localPlayer == null || level == null) {
            return;
        }

        TdmCombatMarkerTracker.TeamVisionSnapshot snapshot = TdmCombatMarkerTracker.INSTANCE.snapshot();
        if (!snapshot.hasLocalTeam()
                || snapshot.localPlayerId() == null
                || !snapshot.localPlayerId().equals(localPlayer.getUUID())) {
            return;
        }
        for (Map.Entry<UUID, String> entry : snapshot.teamByPlayer().entrySet()) {
            UUID playerId = entry.getKey();
            if (playerId == null || playerId.equals(localPlayer.getUUID()) || !snapshot.isLiving(playerId)) {
                continue;
            }

            Player tracked = level.getPlayerByUUID(playerId);
            if (tracked == null || !tracked.isAlive() || tracked.isRemoved()) {
                continue;
            }

            if (snapshot.isInvincible(playerId) && localPlayer.hasLineOfSight(tracked)) {
                ScreenProjection invincibleProjection = projectWorldToScreen(
                        minecraft,
                        partialTick,
                        interpolatePlayerHeadPos(tracked, partialTick, INVINCIBILITY_MARKER_HEAD_OFFSET),
                        screenWidth,
                        screenHeight);
                if (invincibleProjection != null) {
                    drawInvincibilityMarker(graphics, invincibleProjection.x(), invincibleProjection.y(), partialTick);
                }
            }

        }
    }

    private void drawInvincibilityMarker(GuiGraphics graphics, int centerX, int centerY, float partialTick) {
        int half = INVINCIBILITY_MARKER_SIZE / 2;
        int left = centerX - half;
        int top = centerY - half;
        int right = left + INVINCIBILITY_MARKER_SIZE;
        int bottom = top + INVINCIBILITY_MARKER_SIZE;

        float wave = 0.5f + 0.5f * Mth.sin((System.currentTimeMillis() / 120.0f) + partialTick);
        int pulseAlpha = 145 + (int) (wave * 65.0f);
        int fillAlpha = 170 + (int) (wave * 50.0f);

        graphics.fill(left - 2, top - 2, right + 2, bottom + 2, withAlpha(INVINCIBILITY_MARKER_OUTLINE, pulseAlpha));
        graphics.fill(left - 1, top - 1, right + 1, bottom + 1, withAlpha(0xFF000000, 110));
        graphics.fill(left, top, right, bottom, withAlpha(INVINCIBILITY_MARKER_COLOR, fillAlpha));
    }

    private ScreenProjection projectWorldToScreen(Minecraft minecraft,
            float partialTick,
            Vec3 worldPos,
            int screenWidth,
            int screenHeight) {
        if (minecraft.gameRenderer == null) {
            return null;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        if (camera == null || !camera.isInitialized()) {
            return null;
        }

        Vec3 cameraPos = camera.getPosition();
        Vec3 relative = worldPos.subtract(cameraPos);

        Vec3 forward = toVec3(camera.getLookVector()).normalize();
        Vec3 up = toVec3(camera.getUpVector()).normalize();
        Vec3 right = toVec3(camera.getLeftVector()).scale(-1.0D).normalize();

        double depth = relative.dot(forward);
        if (depth <= 0.05D) {
            return null;
        }

        double horizontal = relative.dot(right);
        double vertical = relative.dot(up);

        Matrix4f projection = RenderSystem.getProjectionMatrix();
        double focalLengthX = screenWidth * projection.m00() * 0.5D;
        double focalLengthY = screenHeight * projection.m11() * 0.5D;

        int screenX = (int) Math.round((screenWidth * 0.5D) + (horizontal * focalLengthX / depth));
        int screenY = (int) Math.round((screenHeight * 0.5D) - (vertical * focalLengthY / depth));

        if (screenX < -COMBAT_MARKER_SCREEN_MARGIN || screenX > screenWidth + COMBAT_MARKER_SCREEN_MARGIN
                || screenY < -COMBAT_MARKER_SCREEN_MARGIN || screenY > screenHeight + COMBAT_MARKER_SCREEN_MARGIN) {
            return null;
        }

        return new ScreenProjection(screenX, screenY, depth);
    }

    private Vec3 interpolatePlayerHeadPos(Player player, float partialTick, double headOffset) {
        return player.getEyePosition(partialTick).add(0.0D, headOffset, 0.0D);
    }

    private Vec3 toVec3(Vector3f vector) {
        return new Vec3(vector.x(), vector.y(), vector.z());
    }

    private void renderDeathCamPanel(GuiGraphics graphics, Font font, int screenWidth, int screenHeight) {
        Minecraft minecraft = Minecraft.getInstance();
        // Death also switches the player to spectator mode until the server respawns them.
        if (ClientTdmState.isDead()) {
            String killer = ClientTdmState.killerName();
            String team = teamOf(killer, ClientTdmState.teamPlayersSnapshot());
            TdmPhaseHud.death(graphics, font, screenWidth, screenHeight, killer,
                    team.isBlank() ? "" : teamNameLabel(team));
        } else if ("PLAYING".equals(ClientTdmState.currentPhase())
                && minecraft.player != null && minecraft.player.isSpectator()) {
            Entity camera = minecraft.getCameraEntity();
            boolean following = camera != null && camera != minecraft.player;
            String team = following && camera instanceof Player player
                    ? teamOf(player.getGameProfile().getName(), ClientTdmState.teamPlayersSnapshot()) : "";
            TdmPhaseHud.spectate(graphics, font, screenWidth, screenHeight,
                    following ? camera.getName().getString() : "", team.isBlank() ? "" : teamNameLabel(team));
        }
    }

    private String teamOf(String playerName, Map<String, List<PlayerInfo>> roster) {
        if (playerName == null || playerName.isBlank()) return "";
        for (Map.Entry<String, List<PlayerInfo>> entry : roster.entrySet()) {
            for (PlayerInfo player : entry.getValue()) {
                if (player != null && playerName.equals(player.name())) return entry.getKey();
            }
        }
        return "";
    }

    private int resolveKillFeedTeamColor(String playerName, int fallbackColor, Map<String, List<PlayerInfo>> roster) {
        if (playerName == null || playerName.isBlank()) {
            return fallbackColor;
        }

        LocalPlayer localPlayer = Minecraft.getInstance().player;
        if (localPlayer != null && playerName.equals(localPlayer.getGameProfile().getName())) {
            return 0xFFFFD54A;
        }

        return TeamHudStyle.accent(ClientMatchState.teamStandings(), teamOf(playerName, roster), fallbackColor, true);
    }

    private KillFeedRowLayout measureKillFeedRow(Font font, KillFeedEntry entry, int maxWidth) {
        return entry.blunder()
                ? measureKillFeedBlunderRow(font, entry, maxWidth)
                : measureKillFeedStandardRow(font, entry, maxWidth);
    }

    private KillFeedRowLayout measureKillFeedBlunderRow(Font font, KillFeedEntry entry, int maxWidth) {
        int gap = KILL_FEED_TEXT_GAP;
        int killerWidth = font.width(entry.killerName());
        int blunderWidth = font.width(Component.translatable("hud.codpattern.tdm.kill_feed.blunder").getString());
        if (killerWidth + gap + blunderWidth <= maxWidth) {
            return new KillFeedRowLayout(killerWidth, blunderWidth, 0, gap, 0);
        }

        int[] widths = allocateKillFeedTextWidths(Math.max(0, maxWidth - gap), killerWidth, blunderWidth);
        return new KillFeedRowLayout(widths[0], widths[1], 0, gap, 0);
    }

    private KillFeedRowLayout measureKillFeedStandardRow(Font font, KillFeedEntry entry, int maxWidth) {
        int gap = KILL_FEED_TEXT_GAP;
        int killerWidth = font.width(entry.killerName());
        int victimWidth = font.width(entry.victimName());
        int centerWidth = killFeedWeaponWidth(font, entry.weaponStack());
        if (killerWidth + gap + centerWidth + gap + victimWidth <= maxWidth) {
            return new KillFeedRowLayout(killerWidth, centerWidth, victimWidth, gap, gap);
        }

        int[] widths = allocateKillFeedTextWidths(Math.max(0, maxWidth - centerWidth - (gap * 2)), killerWidth, victimWidth);
        return new KillFeedRowLayout(widths[0], centerWidth, widths[1], gap, gap);
    }

    private int[] allocateKillFeedTextWidths(int availableWidth, int firstDesiredWidth, int secondDesiredWidth) {
        if (availableWidth <= 0) {
            return new int[] { 0, 0 };
        }
        if (firstDesiredWidth + secondDesiredWidth <= availableWidth) {
            return new int[] { firstDesiredWidth, secondDesiredWidth };
        }

        int minReadableWidth = Math.min(24, availableWidth / 2);
        int firstWidth = Math.min(firstDesiredWidth, minReadableWidth);
        int secondWidth = Math.min(secondDesiredWidth, minReadableWidth);
        int remainingWidth = Math.max(0, availableWidth - firstWidth - secondWidth);

        int firstNeed = Math.max(0, firstDesiredWidth - firstWidth);
        int secondNeed = Math.max(0, secondDesiredWidth - secondWidth);
        int totalNeed = firstNeed + secondNeed;
        if (remainingWidth > 0 && totalNeed > 0) {
            int firstExtra = Math.min(firstNeed, Math.round(remainingWidth * (firstNeed / (float) totalNeed)));
            firstWidth += firstExtra;
            remainingWidth -= firstExtra;

            int secondExtra = Math.min(secondNeed, remainingWidth);
            secondWidth += secondExtra;
            remainingWidth -= secondExtra;

            if (remainingWidth > 0) {
                int firstRemainder = Math.min(firstDesiredWidth - firstWidth, remainingWidth);
                firstWidth += firstRemainder;
                remainingWidth -= firstRemainder;
            }
            if (remainingWidth > 0) {
                secondWidth += Math.min(secondDesiredWidth - secondWidth, remainingWidth);
            }
        }

        return new int[] { firstWidth, secondWidth };
    }

    private int killFeedWeaponWidth(Font font, ItemStack weaponStack) {
        if (weaponStack != null && !weaponStack.isEmpty()) {
            return TaczClientApi.getGunHudTexture(weaponStack) != null
                    ? KILL_FEED_TEXTURE_BASE_WIDTH
                    : KILL_FEED_ICON_BASE_SIZE;
        }
        String fallbackText = Component.translatable("hud.codpattern.tdm.kill_feed.fallback").getString();
        int fallbackWidth = Math.max(KILL_FEED_FALLBACK_BASE_WIDTH, font.width(fallbackText) + 6);
        return fallbackWidth;
    }

    private int withAlpha(int color, int alpha) {
        return (clamp(alpha, 0, 255) << 24) | (color & 0x00FFFFFF);
    }

    private int formatTimeSeconds(int ticks) {
        return Math.max(0, ticks / 20);
    }

    private String formatTime(int ticks) {
        int secondsTotal = formatTimeSeconds(ticks);
        int minutes = secondsTotal / 60;
        int seconds = secondsTotal % 60;
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

}
