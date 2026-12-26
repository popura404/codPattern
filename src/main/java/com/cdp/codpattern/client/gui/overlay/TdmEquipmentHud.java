package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.compat.tacz.client.TaczClientApi;
import com.cdp.codpattern.compat.tacz.client.TaczClientApi.WeaponCard;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterClientCache;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfig;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.core.throwable.ThrowableInventoryState;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.opengl.GL11;

/** Only the built-in team modes use these lower corners. Layout units are pixels at 1920x1080. */
final class TdmEquipmentHud {
    private static final int IVORY = 0xFFF7F6EC;
    private static final int MINT = 0xFFB8E0CC;
    private static final int WARNING = 0xFFFFB598;
    private static final int BAR_WIDTH = 292;
    private static final int CARD_WIDTH = 378;
    private static final int CARD_HEIGHT = 112;
    private static final int GUN_WIDTH = 261;
    private static final int GUN_HEIGHT = GUN_WIDTH / 3;

    private int playerId;
    private long previousFrame;
    private float health;
    private float damageFrom;
    private long damageTime;
    private ResourceLocation lastGun;
    private int lastSlot;
    private int lastRounds;
    private long reloadTime;

    void render(GuiGraphics graphics, Font font, int width, int height, LocalPlayer player,
                String team, int accent) {
        long now = Util.getMillis();
        float hp = Mth.clamp(player.getHealth() / Math.max(1f, player.getMaxHealth()), 0f, 1f);
        if (player.getId() != playerId || now - previousFrame > 600) {
            playerId = player.getId();
            damageFrom = health = hp;
            lastGun = null;
        }
        previousFrame = now;
        float pixel = GuiTextHelper.referenceScale() / 2;
        float scale = Mth.clamp(width / 1920f, 0.60f * pixel, 1.10f * pixel);
        scale = Math.min(scale, Math.min(width / 1080f, height / 620f));
        if (scale <= 0) return;
        int hairline = Math.max(1, Math.round(pixel / scale));
        graphics.pose().pushPose();
        try {
            graphics.pose().scale(scale, scale, 1);
            graphics.pose().translate(Math.round(width * .0265f / scale), Math.round(height * .952f / scale), 0);
            drawIdentity(graphics, font, team, accent, player.getGameProfile().getName(), hp, now, hairline);
            graphics.pose().translate(Math.round(width * .947f / scale) - CARD_WIDTH,
                    Math.round(height * .003f / scale) - CARD_HEIGHT, 0);
            WeaponCard card = TaczClientApi.weaponCard(player).orElse(null);
            if (card != null) {
                drawWeapon(graphics, font, player, card, now, hairline);
            } else {
                lastGun = null;
            }

            // Keep the two slots above native TaCZ gauges too. With an empty hand they sit on the baseline.
            int bottom = card != null ? -6 : TaczClientApi.isGun(player.getMainHandItem())
                    ? Math.min(-6, CARD_HEIGHT - Math.round(72 / scale)) : CARD_HEIGHT;
            drawThrowables(graphics, font, player, bottom);
        } finally {
            graphics.pose().popPose();
        }
    }

    private void drawIdentity(GuiGraphics graphics, Font font, String team, int accent, String player,
                              float hp, long now, int hairline) {
        float trail = damageTrail(now);
        if (hp < health) {
            damageFrom = trail;
            damageTime = now;
        } else if (hp > health) {
            damageFrom = trail = hp;
        }
        health = hp;
        boolean critical = hp <= .35f;
        graphics.fill(0, -39, BAR_WIDTH, -30, 0x9916221D);
        int filled = hp > 0 ? Math.max(1, Math.round(BAR_WIDTH * hp)) : 0;
        int end = Math.round(BAR_WIDTH * trail);
        if (end > filled) graphics.fill(filled, -39, end, -31, WARNING);
        if (filled > 0) graphics.fill(0, -39, filled, -31, critical ? 0xFFEF9A78 : MINT);
        for (int x = BAR_WIDTH / 4; x < BAR_WIDTH; x += BAR_WIDTH / 4) {
            graphics.fill(x, -39, x + hairline, -31, 0xBF26342C);
        }

        String label = GuiTextHelper.ellipsize(font, team, 56);
        text(graphics, font, label, 0, -17, 1.75f, accent);
        int split = Math.round(font.width(label) * 1.75f) + 10;
        graphics.fill(split, -22, split + hairline, 0, 0x85F9F9ED);
        int start = split + 11;
        int endX = BAR_WIDTH;
        if (critical) {
            String warning = Component.translatable("hud.codpattern.tdm.injured").getString();
            endX -= Math.round(font.width(warning) * 1.65f);
            text(graphics, font, warning, endX, -17, 1.65f, WARNING);
            endX -= 8;
        }
        float scale = Math.min(2.45f, Math.max(1.75f, (endX - start) / (float) Math.max(1, font.width(player))));
        text(graphics, font, GuiTextHelper.ellipsize(font, player, (int) ((endX - start) / scale)),
                start, -Math.round(scale * 9), scale, IVORY);
    }

    private float damageTrail(long now) {
        float remaining = 1f - Mth.clamp((now - damageTime - 180) / 360f, 0f, 1f);
        return health + (damageFrom - health) * remaining * remaining;
    }

    private void drawWeapon(GuiGraphics graphics, Font font, LocalPlayer player, WeaponCard card,
                            long now, int hairline) {
        ItemStack stack = player.getMainHandItem();
        int slot = player.getInventory().selected;
        if (!card.gunId().equals(lastGun) || slot != lastSlot) {
            reloadTime = 0;
        } else if (card.rounds() > lastRounds) {
            reloadTime = now;
        }
        lastGun = card.gunId();
        lastSlot = slot;
        lastRounds = card.rounds();
        drawGunImage(graphics, stack, card.texture());
        String name = GuiTextHelper.ellipsize(font, stack.getHoverName(), GUN_WIDTH / 2);
        text(graphics, font, name, GUN_WIDTH - font.width(name) * 2, 92, 2, IVORY);
        graphics.fill(277, 0, 277 + hairline, CARD_HEIGHT, 0x91F3F4E6);

        int color = card.warning() ? WARNING : IVORY;
        float flash = 1 - Mth.clamp((now - reloadTime) / 260f, 0f, 1f);
        if (flash > 0) color = FastColor.ARGB32.lerp(flash, color, MINT);
        String rounds = Integer.toString(card.rounds());
        float size = Math.min(6.5f, 90f / Math.max(1, font.width(rounds) - 1));
        text(graphics, font, rounds, CARD_WIDTH - (font.width(rounds) - 1) * size,
                68 - (font.lineHeight - 2) * size, size, color);

        int reserveWidth = Math.max(1, font.width(card.reserve()) - 1);
        float reserveScale = Math.min(2.55f, 67f / reserveWidth);
        int reserveX = CARD_WIDTH - Math.round(reserveWidth * reserveScale);
        text(graphics, font, card.reserve(), reserveX, 106 - (font.lineHeight - 2) * reserveScale, reserveScale, IVORY);
        for (int i = 0; i < 3; i++) {
            int x = reserveX - 24 + i * 6;
            graphics.fill(x + 1, 92, x + 3, 95, IVORY);
            graphics.fill(x, 95, x + 4, 104, IVORY);
        }
    }

    private static void drawGunImage(GuiGraphics graphics, ItemStack stack, ResourceLocation texture) {
        if (texture == null || MissingTextureAtlasSprite.getLocation().equals(texture)) {
            item(graphics, stack, GUN_WIDTH - GUN_HEIGHT, 0, GUN_HEIGHT);
            return;
        }
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        RenderSystem.enableBlend();
        try {
            graphics.blit(texture, 0, 0, 0, 0, GUN_WIDTH, GUN_HEIGHT, GUN_WIDTH, GUN_HEIGHT);
        } finally {
            if (!blend) RenderSystem.disableBlend();
        }
    }

    static void renderSlots(GuiGraphics graphics, Font font, int width, int height, LocalPlayer player) {
        float scale = Math.min(width / 1080f, height / 620f);
        if (scale <= 0) return;
        graphics.pose().pushPose();
        try {
            int bottom = Math.round(height * .955f) - (TaczClientApi.isGun(player.getMainHandItem()) ? 72 : 0);
            graphics.pose().translate(Math.round(width * .9735f) - CARD_WIDTH * scale, bottom, 0);
            graphics.pose().scale(scale, scale, 1);
            drawThrowables(graphics, font, player, 0);
        } finally {
            graphics.pose().popPose();
        }
    }

    private static void drawThrowables(GuiGraphics graphics, Font font, LocalPlayer player, int bottom) {
        WeaponFilterConfig config = WeaponFilterClientCache.get();
        if (config != null && !config.isThrowablesEnabled()) return;
        int active = ThrowableInventoryService.getActiveSlot(player);
        int x = CARD_WIDTH;
        for (int slot = ThrowableInventoryState.SLOT_COUNT - 1; slot >= 0; slot--) {
            ItemStack stack = ThrowableInventoryService.getDisplayStack(player, slot);
            if (stack.isEmpty()) continue;
            String count = Integer.toString(stack.getCount());
            x -= font.width(count) * 2;
            text(graphics, font, count, x, bottom - 18, 2, slot == active ? WARNING : IVORY);
            x -= 34;
            item(graphics, stack, x, bottom - 32, 32);
            x -= 12;
        }
    }

    private static void item(GuiGraphics graphics, ItemStack stack, int x, int y, int size) {
        graphics.pose().pushPose();
        try {
            graphics.pose().translate(x, y, 0);
            graphics.pose().scale(size / 16f, size / 16f, 1);
            graphics.renderItem(stack, 0, 0);
        } finally {
            graphics.pose().popPose();
        }
    }

    private static void text(GuiGraphics graphics, Font font, String text, float x, float y, float scale, int color) {
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(scale, scale, 1);
        graphics.drawString(font, text, 0, 0, color, true);
        graphics.pose().popPose();
    }
}
