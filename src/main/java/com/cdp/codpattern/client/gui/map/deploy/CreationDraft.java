package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentCreation;
import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.client.gui.map.deploy.DraftStore.Surface;

import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;

/** One unregistered map. Keep incomplete text separate from the server request. */
public final class CreationDraft {
    private record State(UUID id, String mode, String name, String low, String high,
                         Surface first, Surface second, int next, UUID operation, String digest, String target) {
        boolean valid(String target) {
            if (id == null || !target.equals(mode) || name == null || low == null || high == null
                    || next < 0 || next > 2 || next == 0 && (first == null || second == null)) return false;
            if (operation != null && (digest == null || !digest.matches("[0-9a-f]{64}") || this.target == null
                    || this.target.isBlank() || this.target.length() > 64)) return false;
            if (first != null) first.hit();
            if (second != null) second.hit();
            return true;
        }
    }

    private final DraftStore.Slot slot;
    private final LongSupplier millis;
    private final String mode;
    private final boolean restored;
    private final UUID id;
    private UUID operation;
    private String digest, target;
    private String name = "", low = "", high = "";
    private Hit first, second;
    private int next = 1;
    private long version;
    private long due = Long.MAX_VALUE;
    private DeploymentCreation data;

    CreationDraft(String mode, DraftStore.Slot slot, LongSupplier millis) {
        this.slot = slot;
        this.mode = Objects.requireNonNull(mode);
        this.millis = millis;
        State saved = slot.read(State.class, 16 * 1024, value -> value.valid(mode));
        restored = saved != null;
        id = restored ? saved.id : UUID.randomUUID();
        if (restored) {
            name = saved.name;
            low = saved.low;
            high = saved.high;
            first = saved.first == null ? null : saved.first.hit();
            second = saved.second == null ? null : saved.second.hit();
            next = saved.next;
            operation = saved.operation;
            digest = saved.digest;
            target = saved.target;
        }
        rebuild();
    }

    public UUID id() { return id; }
    UUID operation() { return operation; }
    String digest() { return digest; }
    String target() { return target; }
    /** Do not send an extended creation until its reconnect key has been saved locally. */
    boolean submitted(UUID op, String hash) {
        if (op != null && (operation != null || hash == null || !hash.matches("[0-9a-f]{64}"))) return false;
        operation = op;
        digest = hash;
        target = op == null ? null : name.trim();
        due = 0;
        if (flush()) return true;
        if (op != null) {
            // Replace the failed in-memory write too. An unsent operation can never have a receipt.
            operation = null;
            digest = target = null;
            due = 0;
            flush();
        }
        return false;
    }
    public String mode() { return mode; }
    public String name() { return name; }
    public String minY() { return low; }
    public String maxY() { return high; }
    public int next() { return next; }
    public long version() { return version; }
    public DeploymentCreation data() { return data; }
    public boolean restored() { return restored; }
    public boolean memoryOnly() { return slot.memoryOnly(); }
    public boolean dirty() {
        return first != null || second != null || !name.isEmpty() || !low.isEmpty() || !high.isEmpty();
    }
    public boolean pending() { return due != Long.MAX_VALUE || memoryOnly(); }

    public void name(String text) {
        if (name.equals(text)) return;
        name = Objects.requireNonNull(text);
        changed();
    }

    public void heights(String minY, String maxY) {
        if (low.equals(minY) && high.equals(maxY)) return;
        low = Objects.requireNonNull(minY);
        high = Objects.requireNonNull(maxY);
        changed();
    }

    public void useCorners() { heights("", ""); }

    public String validate() {
        if ((!low.isEmpty() || !high.isEmpty()) && data.minY() == null) return "invalid_height";
        return data.validate();
    }

    public void next(int corner) {
        if (corner < 0 || corner > 2 || next == corner || corner == 0 && (first == null || second == null)) return;
        next = corner;
        changed();
    }

    public boolean pick(Hit hit) { return move(next, hit); }

    public boolean move(int corner, Hit hit) {
        if (hit == null || !hit.valid() || (corner != 1 && corner != 2)) return false;
        if (corner == 1) first = hit;
        else second = hit;
        next = first == null ? 1 : second == null ? 2 : 0;
        changed();
        return true;
    }

    public void reset() {
        if (first == null && second == null && next == 1) return;
        first = second = null;
        next = 1;
        changed();
    }

    private void changed() {
        version++;
        rebuild();
        due = millis.getAsLong() + 750;
    }

    private void rebuild() {
        Integer min = height(low);
        Integer max = height(high);
        if (min == null || max == null || min > max) min = max = null;
        data = new DeploymentCreation(mode, name, first, second, min, max);
    }

    static Integer height(String value) {
        if (value.isBlank()) return null;
        try {
            int y = Integer.parseInt(value.trim());
            return Surface.representableY(y) ? y : null;
        } catch (NumberFormatException incomplete) {
            return null;
        }
    }

    public void tick() {
        if (due != Long.MAX_VALUE && millis.getAsLong() >= due) flush();
    }

    public boolean flush() {
        if (!pending()) return true;
        due = Long.MAX_VALUE;
        return slot.save(dirty() || operation != null ? new State(id, mode, name, low, high,
                Surface.from(first), Surface.from(second), next, operation, digest, target) : null);
    }

    public boolean discard() {
        if (!slot.save(null)) return false;
        operation = null;
        digest = target = null;
        due = Long.MAX_VALUE;
        first = second = null;
        next = 1;
        name = low = high = "";
        version++;
        rebuild();
        return true;
    }
}
