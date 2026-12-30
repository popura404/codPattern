package com.cdp.codpattern.client.gui.screen;

import com.cdp.codpattern.client.gui.modern.FragmentScreen;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.graphics.text.FontPaint;
import icyllis.modernui.text.SpannableStringBuilder;
import icyllis.modernui.text.Spanned;
import icyllis.modernui.text.SpannedString;
import icyllis.modernui.text.style.ForegroundColorSpan;
import icyllis.modernui.text.style.StyleSpan;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.StringDecomposer;

/** The game thread resolves translation keys and owns all navigation and packets. */
abstract class RoomDialogScreen extends FragmentScreen {
    private final Component message;
    private final Component detail;
    private final ActionDialogFragment.Kind kind;
    private final String initialName;
    private ActionDialogFragment fragment;

    RoomDialogScreen(Component title, Component message, Component detail, ActionDialogFragment.Kind kind,
                     String initialName) {
        super(title);
        this.message = message;
        this.detail = detail;
        this.kind = kind;
        this.initialName = initialName;
    }

    @Override
    public final Component getNarrationMessage() {
        return CommonComponents.joinForNarration(title, message, detail);
    }

    @Override
    public final Fragment getFragment() {
        if (fragment == null) {
            String confirm = switch (kind) {
                case VOTE -> Component.translatable("screen.codpattern.vote_dialog.accept").getString();
                case DELETE -> CommonComponents.GUI_YES.getString();
                default -> Component.translatable("screen.codpattern.common.confirm").getString();
            };
            String cancel = switch (kind) {
                case VOTE -> Component.translatable("screen.codpattern.vote_dialog.reject").getString();
                case DELETE -> CommonComponents.GUI_NO.getString();
                case RENAME -> Component.translatable("screen.codpattern.common.cancel").getString();
                case NOTICE -> "";
            };
            String hint = kind == ActionDialogFragment.Kind.RENAME
                    ? Component.translatable("screen.codpattern.rename_backpack.name_label").getString() : "";
            fragment = new ActionDialogFragment(kind, styled(title), styled(message), detail.getString(),
                    confirm, cancel, hint, initialName, name -> onGameThread(() -> confirm(name)),
                    () -> onGameThread(this::onClose));
        }
        return fragment;
    }

    protected abstract void confirm(String name);

    @Override
    public void removed() {
        super.removed();
        // A restored parent Screen must attach a fresh fragment after the last transaction removed it.
        fragment = null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Preserve both legacy section-sign colors and styled components without leaking game objects to MUI. */
    private static CharSequence styled(Component text) {
        var result = new SpannableStringBuilder();
        var run = new StringBuilder();
        class Runs {
            Style style = Style.EMPTY;

            void flush() {
                if (run.isEmpty()) return;
                int start = result.length();
                result.append(run);
                run.setLength(0);
                if (style.getColor() != null) {
                    result.setSpan(new ForegroundColorSpan(0xFF000000 | style.getColor().getValue()),
                            start, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                int weight = (style.isBold() ? FontPaint.BOLD : 0) | (style.isItalic() ? FontPaint.ITALIC : 0);
                if (weight != 0) result.setSpan(new StyleSpan(weight), start, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        var runs = new Runs();
        StringDecomposer.iterateFormatted(text, Style.EMPTY, (index, style, codePoint) -> {
            if (!style.equals(runs.style)) {
                runs.flush();
                runs.style = style;
            }
            run.appendCodePoint(codePoint);
            return true;
        });
        runs.flush();
        return new SpannedString(result);
    }
}
