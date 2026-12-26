package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.team.FreeForAll;
import com.cdp.codpattern.app.match.team.TeamRegistry;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

import static com.cdp.codpattern.client.gui.GuiTextHelper.referenceScaled;

final class ModeRoomRosterRenderer {
    private static final ResourceLocation GUI_ICONS = Objects.requireNonNull(
            ResourceLocation.tryBuild("minecraft", "textures/gui/icons.png"));
    private static final Comparator<PlayerInfo> PLAYER_ORDER = Comparator
            .comparingInt(PlayerInfo::kills).reversed()
            .thenComparingInt(PlayerInfo::deaths)
            .thenComparing(PlayerInfo::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(PlayerInfo::uuid);

    private record Team(Component label, ResourceLocation icon, int accent, int x, int y, int width, List<PlayerInfo> players) {}

    private final List<Team> teams = new ArrayList<>();
    private final int headerHeight;
    private final boolean ranked;
    private final int rowHeight = referenceScaled(16);
    private int height;

    ModeRoomRosterRenderer(int width, String gameType, Map<String, List<PlayerInfo>> playersByTeam, boolean ranked) {
        this.ranked = ranked;
        List<TeamDescriptor> descriptors = ModeRoomTextFormatter.roomTeams(gameType);
        if (descriptors.isEmpty()) {
            headerHeight = 0;
            List<PlayerInfo> players = rankedPlayers(playersByTeam);
            teams.add(new Team(Component.empty(), null, 0, 0, 0, width, players));
            height = rowHeight * Math.max(1, players.size());
            return;
        }
        headerHeight = referenceScaled(17);
        // Keep registered team order and include extra teams reported by the server.
        Map<String, List<PlayerInfo>> remaining = new TreeMap<>(playersByTeam);
        int teamCount = remaining.size();
        for (TeamDescriptor descriptor : descriptors) {
            if (!remaining.containsKey(descriptor.teamName())) teamCount++;
        }
        int columnGap = referenceScaled(8);
        int columns = Math.max(1, Math.min(teamCount, (width + columnGap) / (referenceScaled(128) + columnGap)));
        int columnWidth = (width - (columns - 1) * columnGap) / columns;
        int[] nextY = new int[columns];
        for (TeamDescriptor descriptor : descriptors) {
            addTeam(ModeRoomTextFormatter.teamName(descriptor), TeamRegistry.icon(gameType, descriptor.teamName()).orElse(null),
                    descriptor.accentColor(),
                    remaining.remove(descriptor.teamName()), width, columnWidth, columnGap, nextY);
        }
        remaining.forEach((id, players) -> {
            String key = "screen.codpattern.room.team." + id.toLowerCase(Locale.ROOT);
            Component label = Component.translatableWithFallback(key, id.toUpperCase(Locale.ROOT));
            addTeam(label, null, 0xFFB4C1CE, players, width, columnWidth, columnGap, nextY);
        });
    }

    static List<PlayerInfo> rankedPlayers(Map<String, List<PlayerInfo>> playersByTeam) {
        // The server can grant points unrelated to kills. Its full FFA snapshot is already ranked.
        List<PlayerInfo> ranked = playersByTeam.get(FreeForAll.ROSTER_KEY);
        if (ranked != null) {
            Map<UUID, PlayerInfo> ordered = new LinkedHashMap<>();
            for (PlayerInfo player : ranked) ordered.putIfAbsent(player.uuid(), player);
            return List.copyOf(ordered.values());
        }
        // Older providers may send several roster groups. Never rank a spectator or a player twice.
        Map<UUID, PlayerInfo> players = new HashMap<>();
        playersByTeam.forEach((key, group) -> {
            if ("spectator".equalsIgnoreCase(key)) return;
            for (PlayerInfo player : group) {
                players.merge(player.uuid(), player, (a, b) -> PLAYER_ORDER.compare(a, b) <= 0 ? a : b);
            }
        });
        return players.values().stream().sorted(PLAYER_ORDER).toList();
    }

    private void addTeam(Component label, ResourceLocation icon, int accent, List<PlayerInfo> players, int width,
                         int columnWidth, int gap, int[] nextY) {
        int column = teams.size() % nextY.length;
        int x = column * (columnWidth + gap);
        int teamWidth = column == nextY.length - 1 ? width - x : columnWidth;
        List<PlayerInfo> members = players == null ? List.of() : players.stream().sorted(PLAYER_ORDER).toList();
        teams.add(new Team(label, icon, accent | 0xFF000000, x, nextY[column], teamWidth, members));
        int bottom = nextY[column] + headerHeight + rowHeight * Math.max(1, members.size());
        nextY[column] = bottom + referenceScaled(7);
        height = Math.max(height, bottom);
    }

    int height() {
        return height;
    }

    void render(GuiGraphics graphics, Minecraft mc, int x, int y, int clipTop, int clipBottom, float alpha) {
        int padding = referenceScaled(5);
        int lineHeight = GuiTextHelper.referenceLineHeight(mc.font);
        for (Team team : teams) {
            int left = x + team.x();
            int top = y + team.y();
            int rowsTop = top + headerHeight;
            int rows = Math.max(1, team.players().size());
            if (top >= clipBottom || rowsTop + rows * rowHeight <= clipTop) {
                continue;
            }
            if (headerHeight > 0 && top < clipBottom && rowsTop > clipTop) {
                graphics.fill(left, top, left + team.width(), rowsTop, tint(0x55151A1C, alpha));
                graphics.fill(left, top, left + referenceScaled(2), rowsTop, tint(team.accent(), alpha));
                String count = Integer.toString(team.players().size());
                int right = left + team.width() - padding;
                int countWidth = GuiTextHelper.referenceWidth(mc.font, count);
                int textY = top + (headerHeight - lineHeight) / 2;
                int labelX = left + padding;
                if (team.icon() != null) {
                    int size = referenceScaled(12);
                    RenderSystem.enableBlend();
                    RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
                    graphics.blit(team.icon(), labelX, top + (headerHeight - size) / 2, 0f, 0f, size, size, size, size);
                    RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                    labelX += size + referenceScaled(3);
                }
                GuiTextHelper.drawReferenceEllipsizedString(graphics, mc.font, team.label(), labelX, textY,
                        right - countWidth - padding - labelX, tint(team.accent(), alpha), false);
                GuiTextHelper.drawReferenceString(graphics, mc.font, count, right - countWidth, textY,
                        tint(0xFFD5DEDF, alpha), false);
            }
            int first = Math.max(0, (clipTop - rowsTop) / rowHeight);
            int end = Math.min(rows, (clipBottom - rowsTop + rowHeight - 1) / rowHeight);
            if (end <= first) {
                continue;
            }
            if (team.players().isEmpty()) {
                GuiTextHelper.drawReferenceEllipsizedString(graphics, mc.font,
                        Component.translatable("screen.codpattern.room.no_players"), left + padding,
                        rowsTop + (rowHeight - lineHeight) / 2, team.width() - 2 * padding,
                        tint(0xFFB1BCBF, alpha), false);
            } else {
                for (int row = first; row < end; row++) {
                    renderPlayer(graphics, mc, left, rowsTop + row * rowHeight, team.width(), team.players().get(row),
                            row + 1, alpha);
                }
            }
        }
    }

    private void renderPlayer(GuiGraphics graphics, Minecraft mc, int x, int y, int width,
                              PlayerInfo player, int rank, float alpha) {
        int pad = referenceScaled(5);
        int textY = y + (rowHeight - GuiTextHelper.referenceLineHeight(mc.font)) / 2;
        int marker = referenceScaled(3);
        int markerY = y + (rowHeight - marker) / 2;
        graphics.fill(x, y + rowHeight - 1, x + width, y + rowHeight, tint(0x26D7E1E4, alpha));
        graphics.fill(x + pad, markerY, x + pad + marker, markerY + marker,
                tint(player.isAlive() ? 0xFF95D5AE : 0xFFD5817D, alpha));

        int nameX = x + pad + marker + referenceScaled(4);
        if (ranked) {
            int rankWidth = columnWidth(mc.font, Integer.toString(teams.get(0).players().size()));
            GuiTextHelper.drawReferenceRightAlignedEllipsizedString(graphics, mc.font, Integer.toString(rank),
                    nameX + rankWidth, textY, rankWidth, tint(0xFFBDC7C9, alpha), false);
            nameX += rankWidth + pad;
        }
        int pingX = x + width - pad - referenceScaled(10);
        int statRight = pingX - referenceScaled(4);
        String kd = player.kills() + "/" + player.deaths();
        int statWidth = Math.min(columnWidth(mc.font, kd), Math.max(0, (statRight - nameX) / 2));
        GuiTextHelper.drawReferenceRightAlignedEllipsizedString(graphics, mc.font, kd, statRight, textY, statWidth,
                tint(0xFFD9DFDF, alpha), false);
        int nameRight = statRight - statWidth - pad;
        if (player.isReady() || player.isInvincible()) {
            String status = player.isReady() && player.isInvincible() ? "§aR §eINV" : player.isReady() ? "§aR" : "§eINV";
            int statusWidth = Math.min(Math.max(0, nameRight - nameX), columnWidth(mc.font, status));
            GuiTextHelper.drawReferenceRightAlignedEllipsizedString(graphics, mc.font, status, nameRight, textY,
                    statusWidth, tint(0xFFFFFFFF, alpha), false);
            nameRight -= statusWidth + pad;
        }
        boolean local = mc.player != null && mc.player.getUUID().equals(player.uuid());
        GuiTextHelper.drawReferenceEllipsizedString(graphics, mc.font, player.name(), nameX, textY,
                nameRight - nameX, tint(local ? 0xFFFFDE99 : 0xFFF1F4F4, alpha), false);
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
        int pingHeight = referenceScaled(8);
        graphics.blit(GUI_ICONS, pingX, y + (rowHeight - pingHeight) / 2, referenceScaled(10), pingHeight,
                0f, 176f + ModeRoomTextFormatter.pingBucket(player.pingMs()) * 8, 10, 8, 256, 256);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }

    // The ellipsis helper rounds back down to font pixels. Reserve the entire last
    // pixel at fractional scales, otherwise even the one-letter ready flag can be clipped.
    private static int columnWidth(Font font, String text) {
        return (int) Math.ceil(font.width(text) * GuiTextHelper.referenceScale());
    }

    private static int tint(int color, float alpha) {
        return Math.round((color >>> 24) * alpha) << 24 | (color & 0xFFFFFF);
    }
}
