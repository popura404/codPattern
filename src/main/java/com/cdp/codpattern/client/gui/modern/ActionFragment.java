package com.cdp.codpattern.client.gui.modern;

import icyllis.modernui.core.Core;
import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Paint;
import icyllis.modernui.resources.TypedValue;
import icyllis.modernui.util.DataSet;
import icyllis.modernui.view.Gravity;
import icyllis.modernui.view.KeyEvent;
import icyllis.modernui.view.LayoutInflater;
import icyllis.modernui.view.MotionEvent;
import icyllis.modernui.view.View;
import icyllis.modernui.view.ViewGroup;
import icyllis.modernui.widget.Button;
import icyllis.modernui.widget.FrameLayout;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** View state stays on the MUI thread. Controls in the layout are opaque identities here. */
public final class ActionFragment extends Fragment {
    record Item(ActionControl control, String label, int x, int y, int right, int bottom,
                boolean focusable, boolean pointer, boolean drag, int textColor) {}

    private final ActionScreen owner;
    private final Map<ActionControl, ActionButton> buttons = new IdentityHashMap<>();
    private FrameLayout root;
    private List<Item> layout = List.of();
    private ActionControl pendingFocus;
    private boolean binding;

    ActionFragment(ActionScreen owner) { this.owner = owner; }

    void publish(List<Item> next, boolean changeFocus, ActionControl focus) {
        Core.postOnUiThread(() -> {
            layout = next;
            if (changeFocus) pendingFocus = focus;
            if (root != null) bind(changeFocus);
        });
    }

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup container, DataSet state) {
        root = new FrameLayout(requireContext());
        bind(pendingFocus != null);
        return root;
    }

    @Override public void onDestroyView() {
        root = null;
        buttons.clear();
        super.onDestroyView();
    }

    private void bind(boolean changeFocus) {
        binding = true;
        try {
            buttons.entrySet().removeIf(entry -> {
                if (layout.stream().anyMatch(it -> it.control == entry.getKey())) return false;
                root.removeView(entry.getValue());
                return true;
            });
            for (int i = 0; i < layout.size(); ++i) {
                Item item = layout.get(i);
                ActionButton button = buttons.get(item.control);
                if (button == null) {
                    button = new ActionButton(item);
                    buttons.put(item.control, button);
                    root.addView(button, i, button.params());
                } else if (!item.equals(button.item)) {
                    button.update(item);
                    button.setLayoutParams(button.params());
                }
            }
            if (changeFocus) {
                var target = buttons.get(pendingFocus);
                if (target != null) {
                    // A game shortcut can move focus before MUI has received a navigation key.
                    target.setFocusableInTouchMode(true);
                    target.requestFocus();
                }
                else if (root.findFocus() != null) root.findFocus().clearFocus();
                pendingFocus = null;
            }
        } finally {
            binding = false;
        }
    }

    /** The live preview and animated face are underneath. Native press feedback stays with the input view. */
    private final class ActionButton extends Button {
        private Item item;
        private double lastX, lastY;
        private boolean pointerClick;

        ActionButton(Item initial) {
            super(ActionFragment.this.requireContext());
            setBackground(null);
            setForeground(null);
            setSoundEffectsEnabled(false);
            setPadding(0, 0, 0, 0);
            update(initial);
            setOnClickListener(v -> {
                ActionControl control = item.control;
                boolean pointer = pointerClick;
                double x = lastX, y = lastY;
                pointerClick = false;
                owner.dispatch(ActionFragment.this, control, () -> {
                    if (pointer) owner.drag(control, true, x, y, 0, 0);
                    else control.activate();
                });
            });
            setOnFocusChangeListener((v, focused) -> {
                if (!focused) setFocusableInTouchMode(false);
                ActionControl control = item.control;
                if (focused && !binding) owner.dispatch(ActionFragment.this, control, () -> owner.focusControl(control));
            });
        }

        void update(Item next) {
            if (item == null || !next.label.equals(item.label)) setText(next.label);
            item = next;
            setFocusable(next.focusable);
            if (next.textColor != 0) {
                setTextColor(next.textColor);
                setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(1, (next.bottom - next.y) * .52f));
                setSingleLine();
                setGravity(Gravity.CENTER);
            }
        }

        FrameLayout.LayoutParams params() {
            var params = new FrameLayout.LayoutParams(Math.max(1, item.right - item.x),
                    Math.max(1, item.bottom - item.y), Gravity.LEFT | Gravity.TOP);
            params.leftMargin = item.x;
            params.topMargin = item.y;
            return params;
        }

        @Override public boolean onKeyDown(int key, KeyEvent event) {
            pointerClick = false;
            return super.onKeyDown(key == KeyEvent.KEY_SPACE ? KeyEvent.KEY_ENTER : key, event);
        }

        @Override public boolean onKeyUp(int key, KeyEvent event) {
            return super.onKeyUp(key == KeyEvent.KEY_SPACE ? KeyEvent.KEY_ENTER : key, event);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!item.pointer || (event.getButtonState() & ~MotionEvent.BUTTON_PRIMARY) != 0) return false;
            int action = event.getActionMasked();
            boolean down = action == MotionEvent.ACTION_DOWN;
            if (!item.drag) {
                pointerClick = action == MotionEvent.ACTION_UP;
                lastX = event.getRawX();
                lastY = event.getRawY();
                return super.onTouchEvent(event);
            }
            if (down || action == MotionEvent.ACTION_MOVE) {
                double x = event.getRawX(), y = event.getRawY(), dx = x - lastX, dy = y - lastY;
                lastX = x;
                lastY = y;
                ActionControl control = item.control;
                owner.dispatch(ActionFragment.this, control, () -> owner.drag(control, down, x, y, dx, dy));
            }
            return true;
        }

        @Override protected void onDraw(Canvas canvas) {
            if (item.textColor != 0) {
                canvas.drawColor(0xF6172229);
                super.onDraw(canvas);
            }
            if (!isPressed() && !(item.textColor != 0 && (isHovered() || isFocused()))) return;
            Paint p = Paint.obtain();
            try {
                p.setColor(0x24FFFFFF);
                canvas.drawRect(0, 0, getWidth(), getHeight(), p);
            } finally {
                p.recycle();
            }
        }
    }
}
