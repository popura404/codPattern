package com.cdp.codpattern.client.gui.modern;

import icyllis.modernui.fragment.Fragment;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Screens with live game artwork and a Modern UI fragment for their interactive controls. */
public abstract class ActionScreen extends FragmentScreen {
    private final List<ActionControl> controls = new ArrayList<>();
    private final List<ActionControl> artwork = new ArrayList<>();
    private ActionControl focus;
    private ActionFragment fragment;
    private List<ActionFragment.Item> lastLayout = List.of();
    private boolean requestFocus;

    protected ActionScreen(Component title) { super(title); }

    @Override public final Fragment getFragment() {
        if (fragment == null) fragment = new ActionFragment(this);
        return fragment;
    }

    @Override protected void init() {
        clearControls();
        super.init();
    }

    @Override public void removed() {
        super.removed();
        fragment = null;
        lastLayout = List.of();
    }

    protected final <T extends ActionControl> T addControl(T control) {
        artwork.add(control);
        return addInput(control);
    }

    protected final <T extends ActionControl> T addInput(T control) {
        controls.add(control);
        return control;
    }

    protected final void removeControl(ActionControl control) {
        controls.remove(control);
        artwork.remove(control);
        if (focus == control) focusControl(null);
    }

    protected final void clearControls() {
        if (focus != null) focus.focused = false;
        focus = null;
        requestFocus = false;
        controls.clear();
        artwork.clear();
    }

    protected final List<ActionControl> controls() { return controls; }
    protected List<ActionControl> inputControls() { return controls; }
    protected final ActionControl focusedControl() { return focus; }

    @Override public Component getNarrationMessage() {
        return focus == null ? super.getNarrationMessage()
                : CommonComponents.joinForNarration(getTitle(), focus.createNarrationMessage());
    }

    public void focusControl(ActionControl next) {
        if (next == focus) return;
        if (focus != null) focus.focused = false;
        focus = next;
        if (focus != null) focus.focused = true;
        requestFocus = true;
    }

    protected double physicalX(double x) { return x * minecraft.getWindow().getGuiScale(); }
    protected double physicalY(double y) { return y * minecraft.getWindow().getGuiScale(); }
    protected boolean acceptsInput(ActionControl control) { return true; }
    protected ScreenRectangle hitBounds(ActionControl control) { return control.hitBounds(); }

    protected final void paintControls(GuiGraphics g, int mouseX, int mouseY, float tick) {
        for (var control : artwork) control.render(g, mouseX, mouseY, tick);
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float tick) {
        paintControls(g, mouseX, mouseY, tick);
        presentControls(g, mouseX, mouseY, tick);
    }

    private static int edge(double position) { return (int) Math.round(position); }

    private void syncControls() {
        if (fragment == null) return;
        var next = new ArrayList<ActionFragment.Item>(controls.size());
        for (var control : inputControls()) {
            if (!control.visible || !control.active || !acceptsInput(control)) continue;
            var bounds = hitBounds(control);
            if (bounds.width() <= 0 || bounds.height() <= 0) continue;
            next.add(new ActionFragment.Item(control, control.getMessage().getString(),
                    edge(physicalX(bounds.left())), edge(physicalY(bounds.top())),
                    edge(physicalX(bounds.right())), edge(physicalY(bounds.bottom())),
                    control.focusable(), control.pointerEnabled(), control.draggable(), control.textColor()));
        }
        if (!requestFocus && next.equals(lastLayout)) return;
        // A transition or a pending room list can temporarily remove the selected button.
        // Restore its native focus once the control is mounted again.
        boolean restoreFocus = focus != null && lastLayout.stream().noneMatch(item -> item.control() == focus)
                && next.stream().anyMatch(item -> item.control() == focus);
        lastLayout = List.copyOf(next);
        fragment.publish(lastLayout, requestFocus || restoreFocus, focus);
        requestFocus = false;
    }

    protected final void presentControls(GuiGraphics g, int mouseX, int mouseY, float tick) {
        syncControls();
        super.render(g, mouseX, mouseY, tick);
    }

    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        // A controller shortcut may have chosen a different native focus target in this same key event.
        if (requestFocus) syncControls();
        return super.keyPressed(key, scanCode, modifiers);
    }

    final void dispatch(ActionFragment source, ActionControl control, Runnable action) {
        onGameThread(() -> {
            if (source == fragment && inputControls().contains(control) && control.active && control.visible
                    && acceptsInput(control)) action.run();
        });
    }

    final void drag(ActionControl control, boolean down, double x, double y, double dx, double dy) {
        double ox = physicalX(0), oy = physicalY(0);
        double sx = physicalX(1) - ox, sy = physicalY(1) - oy;
        if (down) control.onClick((x - ox) / sx, (y - oy) / sy);
        else control.onDrag((x - ox) / sx, (y - oy) / sy, dx / sx, dy / sy);
    }
}
