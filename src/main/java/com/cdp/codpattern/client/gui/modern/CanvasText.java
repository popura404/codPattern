package com.cdp.codpattern.client.gui.modern;

import icyllis.modernui.ModernUI;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Paint;
import icyllis.modernui.graphics.text.FontPaint;
import icyllis.modernui.graphics.text.ShapedText;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.StringDecomposer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Shape glyphs on the render thread. The caller's font still defines the layout and hit boxes. */
final class CanvasText {
    private static final float EM = 32f;
    private static final int MAX_RUNS = 1024;
    private static final int MAX_CACHED_CHARS = 192;
    private final FontPaint face = new FontPaint();
    private final Map<Key, ShapedText> cache = new LinkedHashMap<>(128, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Key, ShapedText> entry) {
            return size() > MAX_RUNS;
        }
    };

    private record Key(String text, int fontStyle, int direction) {}
    private record Run(String text, Style style) {}

    CanvasText() {
        face.setFontSize(EM);
        face.setAntiAlias(true);
        face.setLinearMetrics(true);
    }

    void clear() {
        cache.clear();
    }

    int draw(Canvas canvas, Font font, String s, float x, float y, int argb, boolean shadow) {
        if (s == null || s.isEmpty()) return (int) x;
        int width = font.width(s);
        if (s.indexOf('\u00a7') < 0) {
            return drawLine(canvas, font, List.of(new Run(s, Style.EMPTY)), width, ShapedText.BIDI_DEFAULT_LTR,
                    x, y, argb, shadow);
        }
        Runs runs = new Runs();
        StringDecomposer.iterateFormatted(s, Style.EMPTY, runs);
        return drawLine(canvas, font, runs.finish(), width, ShapedText.BIDI_DEFAULT_LTR, x, y, argb, shadow);
    }

    int draw(Canvas canvas, Font font, FormattedCharSequence s, float x, float y, int argb, boolean shadow) {
        if (s == null) return (int) x;
        Runs runs = new Runs();
        s.accept(runs);
        // Components and split labels already arrive in visual order.
        return drawLine(canvas, font, runs.finish(), font.width(s), ShapedText.BIDI_OVERRIDE_LTR, x, y, argb, shadow);
    }

    private int drawLine(Canvas canvas, Font font, List<Run> runs, int width, int direction,
                         float x, float y, int argb, boolean shadow) {
        if (width <= 0 || runs.isEmpty()) return (int) x;
        var typeface = ModernUI.getSelectedTypeface();
        var locale = ModernUI.getSelectedLocale();
        if (face.getFont() != typeface || !locale.equals(face.getLocale())) {
            clear();
            face.setFont(typeface);
            face.setLocale(locale);
        }
        if ((argb >>> 24) == 0) argb |= 0xFF000000;

        // Measuring the whole line once preserves its right edge even when per-run widths round up.
        int[] widths = null;
        int total = 0;
        if (runs.size() > 1) {
            widths = new int[runs.size()];
            for (int i = 0; i < widths.length; i++) {
                Run run = runs.get(i);
                widths[i] = font.width(FormattedCharSequence.forward(run.text, run.style));
                total += widths[i];
            }
        }

        Paint paint = Paint.obtain();
        try {
            paint.setAntiAlias(true);
            float left = x;
            for (int i = 0; i < runs.size(); i++) {
                Run run = runs.get(i);
                float advance = widths == null ? width : widths[i] * (float) width / Math.max(1, total);
                if (advance <= 0) continue;
                int color = run.style.getColor() == null ? argb
                        : (argb & 0xFF000000) | run.style.getColor().getValue();
                ShapedText text = shape(run, direction);
                if (shadow) {
                    int shade = (color & 0xFF000000) | ((color & 0xFCFCFC) >>> 2);
                    paintRun(canvas, paint, text, run.style, left + 1, y + 1, advance, font.lineHeight, shade);
                }
                paintRun(canvas, paint, text, run.style, left, y, advance, font.lineHeight, color);
                left += advance;
            }
        } finally {
            paint.recycle();
        }
        return (int) x + width + (shadow ? 1 : 0);
    }

    private ShapedText shape(Run run, int direction) {
        int style = (run.style.isBold() ? FontPaint.BOLD : 0) | (run.style.isItalic() ? FontPaint.ITALIC : 0);
        boolean cacheable = run.text.length() <= MAX_CACHED_CHARS && !run.style.isObfuscated();
        Key key = new Key(run.text, style, direction);
        if (cacheable) {
            ShapedText found = cache.get(key);
            if (found != null) return found;
        }
        char[] chars = run.text.toCharArray();
        if (run.style.isObfuscated()) {
            for (int i = 0; i < chars.length; i++) {
                if (!Character.isWhitespace(chars[i])) chars[i] = (char) ThreadLocalRandom.current().nextInt(33, 127);
            }
        }
        face.setFontStyle(style);
        var text = new ShapedText(chars, 0, chars.length, 0, chars.length, direction, face);
        if (cacheable) cache.put(key, text);
        return text;
    }

    private static void paintRun(Canvas canvas, Paint paint, ShapedText text, Style style,
                                 float x, float y, float width, int height, int color) {
        paint.setColor(color);
        if (text.getGlyphCount() > 0 && text.getAdvance() > 0) {
            canvas.save();
            try {
                // Minecraft uses a nine-unit line box with its baseline two units above the bottom.
                canvas.translate(x, y + height - 2f);
                canvas.scale(width / text.getAdvance(), (height - 1f) / EM);
                canvas.drawShapedText(text, 0, 0, paint);
            } finally {
                canvas.restore();
            }
        }
        if (style.isUnderlined()) canvas.drawRect(x, y + height - 1, x + width, y + height, paint);
        if (style.isStrikethrough()) canvas.drawRect(x, y + height / 2, x + width, y + height / 2 + 1, paint);
    }

    private static final class Runs implements FormattedCharSink {
        private final List<Run> runs = new ArrayList<>(2);
        private final StringBuilder buffer = new StringBuilder();
        private Style current = Style.EMPTY;

        @Override public boolean accept(int index, Style style, int codePoint) {
            if (!style.equals(current)) {
                endRun();
                current = style;
            }
            buffer.appendCodePoint(codePoint);
            return true;
        }

        private void endRun() {
            if (buffer.isEmpty()) return;
            runs.add(new Run(buffer.toString(), current));
            buffer.setLength(0);
        }

        List<Run> finish() {
            endRun();
            return runs;
        }
    }
}
