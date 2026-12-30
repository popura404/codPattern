package com.cdp.codpattern.compat.tacz.client;

import com.cdp.codpattern.client.gui.modern.ActionControl;
import com.cdp.codpattern.client.gui.modern.UiCanvas;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackEquipmentRenderer;
import com.cdp.codpattern.client.gui.screen.backpack.BackpackUi;
import com.cdp.codpattern.client.gui.screen.backpack.WeaponCatalog;
import com.cdp.codpattern.client.refit.AttachmentRefitClientState;
import com.cdp.codpattern.core.refit.AttachmentRefitInventory;
import com.cdp.codpattern.core.refit.RefitAction;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.sound.SoundPlayManager;
import com.tacz.guns.sound.SoundManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Only visible rows are widgets. Real attachments retain their exact TaCZ inventory indices. */
final class RefitCandidateList {
    private static final int GAP = 2;
    private static final int SCROLL_MS = 160;

    private record Entry(int slot, ItemStack stack) {}
    private final List<Entry> entries = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private final Consumer<ActionControl> add, remove, focus;
    private final Runnable returnToSlots;
    private AttachmentType type;
    private ItemStack installed = ItemStack.EMPTY;
    private int gunSlot;
    private ScrollBar bar;
    private int left, top, width, bottom, rowHeight, barGap, barWidth, firstVisible;
    private ScreenRectangle rowButton;
    private int installedSlot = -1, lastPressedSlot = -1;
    private double scroll, target, start;
    private long scrollTime;

    RefitCandidateList(Consumer<ActionControl> add, Consumer<ActionControl> remove, Consumer<ActionControl> focus,
                       Runnable returnToSlots) {
        this.add = add;
        this.remove = remove;
        this.focus = focus;
        this.returnToSlots = returnToSlots;
    }

    void begin(AttachmentType nextType) {
        if (nextType != type) {
            scroll = target = start = 0;
        }
        type = nextType;
        rows.clear();
        entries.clear();
        bar = null;
        installed = ItemStack.EMPTY;
        gunSlot = -1;
        firstVisible = 0;
        installedSlot = -1;
    }

    void layout(WeaponCatalog.NativeCardColumn column, int y, int endY, int h, AttachmentRefitInventory inventory) {
        top = y;
        barGap = Math.max(1, Math.round(BackpackUi.LOADOUT_CARD_GAP * column.scale()));
        barWidth = barGap;
        bottom = Math.max(y + 1, endY);
        rowHeight = h;
        rowButton = column.nativeButtonBounds(0, rowHeight);
        left = rowButton.left();
        width = rowButton.width();
        gunSlot = inventory.selected;
        ItemStack gun = inventory.getSelected();
        var gunItem = IGun.getIGunOrNull(gun);
        if (gunItem != null) {
            installed = gunItem.getAttachment(gun, type);
            var installedItem = IAttachment.getIAttachmentOrNull(installed);
            var installedId = installedItem == null ? null : installedItem.getAttachmentId(installed);
            int bestMatch = -1;
            for (int index = 0; index < inventory.getContainerSize(); index++) {
                var stack = inventory.getItem(index);
                var attachment = IAttachment.getIAttachmentOrNull(stack);
                if (attachment != null && attachment.getType(stack) == type && gunItem.allowAttachment(gun, stack)) {
                    entries.add(new Entry(index, stack));
                    if (installedId != null && installedId.equals(attachment.getAttachmentId(stack))) {
                        // Configured variants can share an ID. Keep the actual variant selected after an ACK.
                        int match = (ItemStack.isSameItemSameTags(installed, stack) ? 2 : 0) + (lastPressedSlot == index ? 1 : 0);
                        if (match > bestMatch) {
                            installedSlot = index;
                            bestMatch = match;
                        }
                    }
                }
            }
        }
        int max = maxScroll();
        scroll = Math.min(scroll, max);
        target = Math.min(target, max);
        start = Math.min(start, max);
        if (max > 0) {
            bar = new ScrollBar();
            add.accept(bar);
        }
        updateRows();
    }

    private int size() { return type == AttachmentType.NONE ? 0 : entries.size() + 1; }

    private int step() { return rowHeight + GAP; }

    private int maxScroll() {
        return Math.max(0, size() * step() - GAP - (bottom - top));
    }

    private boolean contains(double x, double y) {
        return x >= left && x < left + width + (bar == null ? 0 : barGap + barWidth) && y >= top && y < bottom;
    }

    boolean wheel(double x, double y, double delta) {
        if (bar == null || !contains(x, y) || delta == 0) return false;
        animateTo(target - delta * step() * 1.5);
        return true;
    }

    boolean key(int key, ActionControl focused) {
        int position = rows.indexOf(focused);
        if (position >= 0) {
            int current = firstVisible + position;
            int pageSize = Math.max(1, (bottom - top) / step());
            int index = switch (key) {
                case GLFW.GLFW_KEY_UP -> current - 1;
                case GLFW.GLFW_KEY_DOWN -> current + 1;
                case GLFW.GLFW_KEY_PAGE_UP -> Math.max(0, current - pageSize);
                case GLFW.GLFW_KEY_PAGE_DOWN -> Math.min(size() - 1, current + pageSize);
                case GLFW.GLFW_KEY_HOME -> 0;
                case GLFW.GLFW_KEY_END -> size() - 1;
                default -> -1;
            };
            if (index < 0 || index >= size()) return false;
            int y = index * step();
            scroll = target = start = Mth.clamp(scroll, Math.max(0, y + rowHeight - (bottom - top)), y);
            updateRows();
            focus.accept(rows.get(index - firstVisible));
            return true;
        }
        if (bar == null || focused != bar) return false;
        switch (key) {
            case GLFW.GLFW_KEY_HOME -> animateTo(0);
            case GLFW.GLFW_KEY_END -> animateTo(maxScroll());
            case GLFW.GLFW_KEY_PAGE_UP -> animateTo(target - (bottom - top - rowHeight));
            case GLFW.GLFW_KEY_PAGE_DOWN -> animateTo(target + (bottom - top - rowHeight));
            default -> { return false; }
        }
        return true;
    }

    private void animateTo(double next) {
        long now = Util.getMillis();
        advance(now);
        start = scroll;
        target = Mth.clamp(next, 0, maxScroll());
        scrollTime = now;
    }

    private void advance(long now) {
        if (scroll == target) return;
        double remaining = 1 - Mth.clamp((now - scrollTime) / (double) SCROLL_MS, 0, 1);
        scroll = target + (start - target) * remaining * remaining * remaining;
        updateRows();
    }

    private void updateRows() {
        int pixels = (int) Math.round(scroll);
        int first = Math.min(size(), (pixels + step() - rowButton.bottom()) / step());
        int end = Mth.clamp(Mth.positiveCeilDiv(pixels + bottom - top - rowButton.top(), step()), first, size());
        if (rows.size() != end - first || firstVisible != first) {
            rows.forEach(remove);
            rows.clear();
            firstVisible = first;
            for (int i = first; i < end; i++) {
                Row row = new Row(i == 0 ? new Entry(-1, ItemStack.EMPTY) : entries.get(i - 1));
                rows.add(row);
                add.accept(row);
            }
        }
        for (int i = 0; i < rows.size(); i++) rows.get(i).setY(top + (first + i) * step() - pixels + rowButton.top());
    }

    /** Advance once per frame. Null is outside the list; an empty stack is the no-attachment row. */
    @Nullable ItemStack hoveredCandidate(double mx, double my) {
        advance(Util.getMillis());
        for (Row row : rows) {
            if (row.isMouseOver(mx, my)) return row.entry.stack();
        }
        return null;
    }

    void render(GuiGraphics g, int mx, int my, float partialTick) {
        if (rows.isEmpty()) return;
        BackpackEquipmentRenderer.clipped(g, left, top, left + width + barGap + barWidth, bottom, () -> {
            for (Row row : rows) row.render(g, mx, my, partialTick);
            if (bar != null) bar.render(g, mx, my, partialTick);
        });
    }

    @Nullable ItemStack focusedCandidate(@Nullable ActionControl focused) {
        return focused instanceof Row row && rows.contains(row) ? row.entry.stack() : null;
    }

    private void choose(Entry entry) {
        var player = Minecraft.getInstance().player;
        if (player == null || !AttachmentRefitClientState.acceptsTaczOperations() || player.getInventory().selected != gunSlot) return;
        // Only the session catalog's index crosses the network. The server checks the attachment and gun again.
        if (entry.slot() >= 0) {
            lastPressedSlot = entry.slot();
            SoundPlayManager.playerRefitSound(entry.stack(), player, SoundManager.INSTALL_SOUND);
            AttachmentRefitClientState.enqueueOperation(RefitAction.install(entry.slot(), gunSlot, type));
        } else if (!installed.isEmpty()) {
            SoundPlayManager.playerRefitSound(installed, player, SoundManager.UNINSTALL_SOUND);
            AttachmentRefitClientState.enqueueOperation(RefitAction.unload(gunSlot, type));
        }
        returnToSlots.run();
    }

    private final class Row extends ActionControl {
        final Entry entry;

        Row(Entry entry) {
            super(rowButton.left(), top + rowButton.top(), rowButton.width(), rowButton.height(),
                    entry.slot() < 0 ? Component.translatable("screen.codpattern.refit.no_attachment")
                            : Component.literal(ChatFormatting.stripFormatting(entry.stack().getHoverName().getString())),
                    ignored -> choose(entry));
            this.entry = entry;
        }

        private boolean selected() {
            return entry.slot() < 0 ? installed.isEmpty() : entry.slot() == installedSlot;
        }

        @Override protected void renderWidget(GuiGraphics g, int mx, int my, float tick) {
            RefitSlotPainter.candidate(g, this, entry.stack(), rowHeight, selected());
        }

        @Override public ScreenRectangle hitBounds() {
            int y = Math.max(top, getY());
            return new ScreenRectangle(getX(), y, getWidth(), Math.max(0, Math.min(bottom, getY() + getHeight()) - y));
        }

        @Override public boolean isMouseOver(double x, double y) {
            return contains(x, y) && super.isMouseOver(x, y);
        }
    }

    private final class ScrollBar extends ActionControl {
        private double grab;

        ScrollBar() {
            super(left + RefitCandidateList.this.width + barGap, top, barWidth, bottom - top,
                    Component.translatable("screen.codpattern.refit.scrollbar"), ignored -> {});
        }

        private int thumbHeight() { return Math.min(height, Math.max(10, height * height / (height + maxScroll()))); }

        private int thumbY() { return top + (int) Math.round(scroll / maxScroll() * (height - thumbHeight())); }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float partialTick) {
            UiCanvas.of(g).fill(getX(), top, getX() + width, bottom, 0xA53A4856);
            UiCanvas.of(g).fill(getX(), thumbY(), getX() + width, thumbY() + thumbHeight(),
                    isHoveredOrFocused() ? BackpackUi.INK : BackpackUi.INFO);
        }

        @Override
        public boolean draggable() { return true; }

        @Override
        public void onClick(double x, double y) {
            int thumb = thumbY();
            grab = y >= thumb && y < thumb + thumbHeight() ? y - thumb : thumbHeight() / 2.0;
            dragTo(y);
        }

        @Override
        public void onDrag(double x, double y, double dx, double dy) { dragTo(y); }

        private void dragTo(double y) {
            scroll = target = start = Mth.clamp((y - grab - top) / Math.max(1, height - thumbHeight()), 0, 1) * maxScroll();
            updateRows();
        }

    }
}
