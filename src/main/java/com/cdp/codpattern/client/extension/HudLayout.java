package com.cdp.codpattern.client.extension;

import com.cdp.codpattern.client.gui.minimap.MinimapClient;
import com.cdp.codpattern.mixin.accessor.ChatLayoutAccessor;
import com.cdp.codpattern.mixin.accessor.ToastEntryAccessor;
import com.cdp.codpattern.mixin.accessor.ToastLayoutAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Optional, render-thread-only occupancy information for one in-room GUI pass.
 * Reservations are hints for later overlays, never a reason to suppress another overlay.
 */
@Mod.EventBusSubscriber(modid = "codpattern", value = Dist.CLIENT)
public final class HudLayout {
    /** Scaled GUI coordinates. Right and bottom edges are exclusive. */
    public record Bounds(int left, int top, int right, int bottom) {
        public Bounds {
            if (left >= right || top >= bottom) throw new IllegalArgumentException("Empty HUD bounds");
        }

        public boolean intersects(Bounds other) {
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }

        Bounds clip(int width, int height) {
            if (right <= 0 || bottom <= 0 || left >= width || top >= height) return null;
            if (left >= 0 && top >= 0 && right <= width && bottom <= height) return this;
            return new Bounds(Math.max(0, left), Math.max(0, top), Math.min(width, right), Math.min(height, bottom));
        }
    }

    private static HudLayout current;
    private final int width, height;
    private final BooleanSupplier valid;
    private final Map<ResourceLocation, Bounds> panels = new LinkedHashMap<>();
    private Bounds chat, notifications, minimap;
    private boolean expired;

    HudLayout(int width, int height, BooleanSupplier valid) {
        this.width = width;
        this.height = height;
        this.valid = valid;
    }

    /** Available during HUD rendering only. Never cache across passes. */
    public static Optional<HudLayout> current() {
        return current != null && current.active() ? Optional.of(current) : Optional.empty();
    }

    private boolean active() {
        if (!expired && !valid.getAsBoolean()) expired = true;
        return !expired;
    }

    public Optional<Bounds> chat() { return active() ? Optional.ofNullable(chat) : Optional.empty(); }
    public Optional<Bounds> notifications() { return active() ? Optional.ofNullable(notifications) : Optional.empty(); }
    public Optional<Bounds> minimap() { return active() ? Optional.ofNullable(minimap) : Optional.empty(); }

    /** Publish the area actually used by this overlay. A second call with the same key replaces it. */
    public boolean reserve(ResourceLocation panel, Bounds bounds) {
        if (!active() || panel == null || bounds == null) return false;
        Bounds clipped = bounds.clip(width, height);
        if (clipped == null) {
            panels.remove(panel);
            return false;
        }
        panels.put(panel, clipped);
        return true;
    }

    public Map<ResourceLocation, Bounds> reservations() {
        return active() ? Map.copyOf(panels) : Map.of();
    }

    static boolean sameFrame(Object session, Object now, int width, int height, double scale,
                             int currentWidth, int currentHeight, double currentScale, boolean hidden) {
        return !hidden && session != null && session == now && width == currentWidth
                && height == currentHeight && scale == currentScale;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void begin(RenderGuiEvent.Pre event) {
        clear();
        var mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.level == null || mc.player == null) return;
        var session = MinimapClient.currentSession().orElse(null);
        if (session == null) return;
        int width = event.getWindow().getGuiScaledWidth();
        int height = event.getWindow().getGuiScaledHeight();
        double scale = event.getWindow().getGuiScale();
        if (width <= 0 || height <= 0) return;
        var layout = new HudLayout(width, height, () -> mc.isSameThread()
                && sameFrame(session, MinimapClient.currentSession().orElse(null), width, height, scale,
                mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(),
                mc.getWindow().getGuiScale(), mc.options.hideGui));
        MinimapClient.visibleBounds(height).ifPresent(bounds ->
                layout.minimap = new Bounds(bounds.x(), bounds.y(), bounds.right(), bounds.bottom()).clip(width, height));
        if (mc.getToasts() instanceof ToastLayoutAccessor view) {
            for (Object entry : view.codpattern$visibleToasts()) {
                if (entry instanceof ToastEntryAccessor item) {
                    layout.includeToast(item.codpattern$firstSlot(), item.codpattern$slots(), item.codpattern$toast().width());
                }
            }
        }
        current = layout;
    }

    // The toast renderer runs after overlays. Reserve the full slide-in width and a
    // conservative envelope over currently assigned slots, including variable-width toasts.
    void includeToast(int first, int slots, int pixels) {
        if (pixels <= 0 || slots <= 0) return;
        int left = Math.max(0, width - pixels);
        int top = first * Toast.SLOT_HEIGHT;
        int bottom = Math.min(height, (first + slots) * Toast.SLOT_HEIGHT);
        if (top >= bottom) return;
        notifications = notifications == null ? new Bounds(left, top, width, bottom)
                : new Bounds(Math.min(left, notifications.left), Math.min(top, notifications.top),
                width, Math.max(bottom, notifications.bottom));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void measureChat(CustomizeGuiOverlayEvent.Chat event) {
        if (current == null || !current.active()) return;
        var mc = Minecraft.getInstance();
        var component = mc.gui.getChat();
        if (mc.options.chatVisibility().get() == ChatVisiblity.HIDDEN ||
                !(component instanceof ChatLayoutAccessor view)) return;
        var lines = view.codpattern$lines();
        if (lines.isEmpty()) return;
        int from = Math.max(0, view.codpattern$scrollOffset());
        int count = Math.min(component.getLinesPerPage(), lines.size() - from);
        int shown = 0;
        for (int i = 0; i < count; i++) {
            if (mc.screen instanceof ChatScreen || mc.gui.getGuiTicks() - lines.get(from + i).addedTime() < 200) {
                shown = i + 1;
            }
        }
        current.chat = current.chatBounds(event.getPosX(), event.getPosY(), component.getWidth(),
                component.getScale(), view.codpattern$lineHeight(), shown, mc.getChatListener().queueSize() > 0);
    }

    // ForgeGui offsets the vanilla baseline by (posY - vanillaY) / chatScale before ChatComponent scales.
    Bounds chatBounds(int x, int y, int chatWidth, double scale, int lineHeight, int rows, boolean queued) {
        if ((rows == 0 && !queued) || scale <= 0 || chatWidth <= 0) return null;
        int vanillaY = height - 40;
        double baseline = Math.floor(vanillaY / scale) * scale + (y - vanillaY) / scale;
        int top = (int) Math.floor(baseline - rows * lineHeight * scale) - 1;
        int bottom = (int) Math.ceil(baseline + (queued ? 9 * scale : 0)) + 1;
        return new Bounds(x, top, x + chatWidth + 12, bottom).clip(width, height);
    }

    static void clear() {
        if (current != null) current.expired = true;
        current = null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void end(RenderGuiEvent.Post event) { clear(); }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    // RenderGuiEvent.Post can be skipped if another handler cancels Pre.
    @SubscribeEvent
    public static void finishTick(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.END) clear();
    }
}
