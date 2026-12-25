package com.cdp.codpattern.client.gui.screen;

import java.util.Optional;
import java.util.regex.Pattern;

/** Pure editor state: filling a position never changes the saved baseline. */
public final class EndTeleportDraft {
    private static final Pattern DIMENSION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    public record Value(String dimension, int x, int y, int z, float yaw) {
        public Value {
            yaw %= 360;
            if (yaw >= 180) yaw -= 360;
            if (yaw < -180) yaw += 360;
            if (yaw == 0) yaw = 0; // canonicalize negative zero
        }
    }
    private Value saved;
    private String dimension = "";
    private String yaw = "";
    private String x = "", y = "", z = "";

    public void load(Value value, Value current) {
        saved = value;
        if (value != null) fill(value);
        else { dimension = current.dimension(); yaw = Float.toString(current.yaw()); x = y = z = ""; }
    }
    public void baseline(Value value) { saved = value; }
    public void fill(Value value) {
        dimension = value.dimension(); yaw = Float.toString(value.yaw());
        x = Integer.toString(value.x()); y = Integer.toString(value.y()); z = Integer.toString(value.z());
    }
    public void coordinates(String x, String y, String z) { this.x = x; this.y = y; this.z = z; }
    public String x() { return x; }
    public String y() { return y; }
    public String z() { return z; }
    public String dimension() { return dimension; }
    public void fields(String dimension, String x, String y, String z, String yaw) {
        this.dimension = dimension;
        coordinates(x, y, z);
        this.yaw = yaw;
    }
    public String rawYaw() { return yaw; }
    public float yaw() {
        try { return Float.parseFloat(yaw.trim()); }
        catch (NumberFormatException invalid) { return Float.NaN; }
    }
    public Optional<Value> value() {
        try {
            float yaw = yaw();
            if (dimension.length() > 128 || !DIMENSION.matcher(dimension).matches() || !Float.isFinite(yaw)) return Optional.empty();
            return Optional.of(new Value(dimension, Integer.parseInt(x.trim()), Integer.parseInt(y.trim()),
                    Integer.parseInt(z.trim()), yaw));
        } catch (NumberFormatException invalid) { return Optional.empty(); }
    }
    public boolean dirty() {
        if (saved == null && x.isBlank() && y.isBlank() && z.isBlank()) return false;
        return value().map(value -> !value.equals(saved)).orElse(true);
    }
    public boolean canSave() { return dirty() && value().isPresent(); }
}
