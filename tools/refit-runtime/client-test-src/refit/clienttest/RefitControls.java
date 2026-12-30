package refit.clienttest;

import com.cdp.codpattern.client.gui.modern.ActionControl;
import com.cdp.codpattern.client.gui.modern.ActionFragment;
import com.cdp.codpattern.client.gui.modern.ActionScreen;
import com.tacz.guns.api.item.attachment.AttachmentType;
import icyllis.modernui.core.Core;
import icyllis.modernui.widget.Button;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

/**
 * Drive the game-thread end of the MUI callbacks synchronously. Some probes intentionally
 * queue multiple actions before the next tick. They do not simulate native OS events.
 */
final class RefitControls {
    private RefitControls() {}

    private static Object field(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(name, e);
        }
    }

    private static Object call(Object owner, String name, Class<?>[] signature, Object... args) {
        try {
            var type = owner instanceof ActionScreen ? ActionScreen.class : owner.getClass();
            var method = type.getDeclaredMethod(name, signature);
            method.setAccessible(true);
            return method.invoke(owner, args);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(name, e);
        }
    }

    @SuppressWarnings("unchecked")
    static List<ActionControl> all(Screen screen) {
        return (List<ActionControl>) call(screen, "inputControls", new Class<?>[0]);
    }

    static List<ActionControl> categories(Screen screen) {
        return all(screen).stream().filter(button -> button.visible
                && ClientProbeMod.key(button.getMessage()).startsWith("tooltip.tacz.attachment.")).toList();
    }

    static AttachmentType category(Screen screen) {
        return (AttachmentType) call(field(screen, "camera"), "slot", new Class<?>[0]);
    }

    static boolean settled(Screen screen) {
        return (float) call(field(screen, "camera"), "progress", new Class<?>[]{long.class}, Util.getMillis()) == 1f;
    }

    static ActionControl focused(Screen screen) {
        return (ActionControl) call(screen, "focusedControl", new Class<?>[0]);
    }

    static int index(ActionControl candidate) {
        return (int) field(field(candidate, "entry"), "slot");
    }

    static ItemStack stack(ActionControl candidate) {
        return ((ItemStack) field(field(candidate, "entry"), "stack")).copy();
    }

    static float value(ActionControl slider) {
        return (float) call(slider, "value", new Class<?>[0]);
    }

    static boolean enabled(Screen screen, ActionControl control) {
        return control.visible && control.active && control.pointerEnabled()
                && (boolean) call(screen, "acceptsInput", new Class<?>[]{ActionControl.class}, control);
    }

    static boolean hit(Screen screen, ActionControl control, double x, double y) {
        var bounds = (ScreenRectangle) call(screen, "hitBounds", new Class<?>[]{ActionControl.class}, control);
        return enabled(screen, control) && x >= bounds.left() && x < bounds.right() && y >= bounds.top() && y < bounds.bottom();
    }

    static void press(Screen screen, ActionControl control, double x, double y) {
        if (!hit(screen, control, x, y)) throw new AssertionError("Control rejected press: " + control.getMessage());
        pointer(screen, control, true, x, y, 0, 0);
    }

    static CompletableFuture<Void> nativeClick(Screen screen, ActionControl control) {
        var fragment = ((ActionScreen) screen).getFragment();
        return CompletableFuture.runAsync(() -> {
            var buttons = (Map<?, ?>) field(fragment, "buttons");
            if (!(buttons.get(control) instanceof Button button) || !button.isAttachedToWindow()
                    || !button.isShown() || !button.isEnabled() || button.getWidth() <= 0 || button.getHeight() <= 0
                    || !button.performClick()) {
                throw new AssertionError("Candidate has no active Modern UI button");
            }
        }, Core::postOnUiThread);
    }

    static void drag(Screen screen, ActionControl control, double x, double y, double dx, double dy) {
        if (!control.draggable()) throw new AssertionError("Missing drag binding: " + control.getMessage());
        pointer(screen, control, false, x, y, dx, dy);
    }

    private static double pixel(Screen screen, String method, double value) {
        return (double) call(screen, method, new Class<?>[]{double.class}, value);
    }

    private static void pointer(Screen screen, ActionControl control, boolean down, double x, double y, double dx, double dy) {
        double px = pixel(screen, "physicalX", x);
        double py = pixel(screen, "physicalY", y);
        double deltaX = px - pixel(screen, "physicalX", x - dx);
        double deltaY = py - pixel(screen, "physicalY", y - dy);
        boolean[] handled = {false};
        Runnable action = () -> {
            call(screen, "drag", new Class<?>[]{ActionControl.class, boolean.class, double.class, double.class,
                    double.class, double.class}, control, down, px, py, deltaX, deltaY);
            handled[0] = true;
        };
        call(screen, "dispatch", new Class<?>[]{ActionFragment.class, ActionControl.class, Runnable.class},
                ((ActionScreen) screen).getFragment(), control, action);
        if (!handled[0]) throw new AssertionError("Inactive control or screen: " + control.getMessage());
    }
}
