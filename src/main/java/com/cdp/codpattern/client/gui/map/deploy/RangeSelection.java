package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentRange;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.client.gui.map.deploy.DraftStore.Surface;
import net.minecraft.core.BlockPos;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/** The in-progress two-corner form is separate from the last range applied to the point draft. */
public final class RangeSelection {
    record Shape(Long first, Long second, Surface a, Surface b) {
        static Shape of(DeploymentRange range) {
            if (range == null) return null;
            return new Shape(range.first() == null ? null : range.first().asLong(),
                    range.second() == null ? null : range.second().asLong(),
                    Surface.from(range.firstHit()), Surface.from(range.secondHit()));
        }

        DeploymentRange range() {
            return new DeploymentRange(first == null ? null : BlockPos.of(first), second == null ? null : BlockPos.of(second),
                    a == null ? null : a.hit(), b == null ? null : b.hit());
        }
    }

    record State(Shape raw, String low, String high, int next, boolean firstHigh) {
        DeploymentRange preview() {
            if (raw == null || low == null || high == null || next < 0 || next > 2
                    || next == 0 && (raw.first == null || raw.second == null)) throw new IllegalArgumentException();
            return adjusted(raw.range(), low, high, firstHigh);
        }
    }

    private final DeploymentRange baseline;
    private final ToIntFunction<DeploymentRange> countOutside;
    private final Consumer<RangeSelection> changed;
    private final State initial;
    private DeploymentRange raw;
    private DeploymentRange data;
    private String low = "", high = "";
    private int next, outside;
    private boolean firstHigh;
    private boolean dirty;
    private long version;

    RangeSelection(DeploymentRange baseline, DeploymentRange applied, DeploymentSnapshot snapshot,
                   State saved, Consumer<RangeSelection> changed) {
        this(baseline, applied, range -> outside(snapshot, range), saved, changed);
    }

    RangeSelection(DeploymentRange baseline, DeploymentRange applied, ToIntFunction<DeploymentRange> countOutside,
                   State saved, Consumer<RangeSelection> changed) {
        this.baseline = baseline;
        this.countOutside = countOutside;
        this.changed = changed;
        raw = new DeploymentRange(applied.firstHit() == null ? baseline.first() : applied.firstHit().block(),
                applied.secondHit() == null ? baseline.second() : applied.secondHit().block(),
                applied.firstHit(), applied.secondHit());
        int a = applied.first().getY(), b = applied.second().getY();
        firstHigh = a > b;
        if (a != raw.first().getY() || b != raw.second().getY()) {
            low = Integer.toString(Math.min(a, b));
            high = Integer.toString(Math.max(a, b));
        }
        initial = state();
        if (saved != null) {
            raw = saved.raw.range();
            low = saved.low;
            high = saved.high;
            next = saved.next;
            firstHigh = saved.firstHigh;
        }
        rebuild();
    }

    public DeploymentRange data() { return data; }
    public int next() { return next; }
    public String minY() { return low; }
    public String maxY() { return high; }
    public int outsideCount() { return outside; }
    public long version() { return version; }
    public boolean dirty() { return dirty; }
    State state() { return new State(Shape.of(raw), low, high, next, firstHigh); }

    public void heights(String minY, String maxY) {
        if (low.equals(minY) && high.equals(maxY)) return;
        low = Objects.requireNonNull(minY);
        high = Objects.requireNonNull(maxY);
        update();
    }

    public void useCorners() { heights("", ""); }

    public String validate() {
        if (!low.isEmpty() || !high.isEmpty()) {
            Integer min = CreationDraft.height(low), max = CreationDraft.height(high);
            if (min == null || max == null || min > max) return "invalid_height";
        }
        return validate(baseline, data);
    }

    static String validate(DeploymentRange baseline, DeploymentRange data) {
        if (data == null) return "incomplete";
        String issue = data.validate();
        if (!issue.isEmpty()) return issue;
        return unverified(baseline.first(), data.first(), data.firstHit())
                || unverified(baseline.second(), data.second(), data.secondHit()) ? "range_invalid" : "";
    }

    private static boolean unverified(BlockPos before, BlockPos after, Hit proof) {
        if (!Surface.representableY(after.getY())) return true;
        if (proof == null) return before.getX() != after.getX() || before.getZ() != after.getZ();
        return proof.face() == null || proof.origin() == null || proof.direction() == null
                || !Double.isFinite(proof.origin().lengthSqr()) || !Double.isFinite(proof.direction().lengthSqr())
                || Math.abs(proof.direction().lengthSqr() - 1) > 1e-5;
    }

    public void next(int corner) {
        if (corner < 0 || corner > 2 || next == corner || corner == 0 && (raw.first() == null || raw.second() == null)) return;
        next = corner;
        update();
    }

    public boolean pick(Hit hit) { return move(next, hit); }

    public boolean move(int corner, Hit hit) {
        if (hit == null || !hit.valid() || corner != 1 && corner != 2
                || unverified(hit.block(), hit.block(), hit)) return false;
        raw = corner == 1 ? new DeploymentRange(hit.block(), raw.second(), hit, raw.secondHit())
                : new DeploymentRange(raw.first(), hit.block(), raw.firstHit(), hit);
        next = raw.first() == null ? 1 : raw.second() == null ? 2 : 0;
        update();
        return true;
    }

    public void reset() {
        raw = new DeploymentRange(null, null, null, null);
        next = 1;
        firstHigh = false;
        update();
    }

    private void update() {
        version++;
        rebuild();
        changed.accept(this);
    }

    private void rebuild() {
        data = adjusted(raw, low, high, firstHigh);
        dirty = !initial.equals(state());
        outside = data.first() == null || data.second() == null ? 0 : countOutside.applyAsInt(data);
    }

    private static DeploymentRange adjusted(DeploymentRange raw, String low, String high, boolean firstHigh) {
        Integer min = CreationDraft.height(low), max = CreationDraft.height(high);
        if (min == null || max == null || min > max) return raw;
        return new DeploymentRange(withHeight(raw.first(), firstHigh ? max : min),
                withHeight(raw.second(), firstHigh ? min : max), raw.firstHit(), raw.secondHit());
    }

    private static BlockPos withHeight(BlockPos pos, int y) {
        return pos == null ? null : new BlockPos(pos.getX(), y, pos.getZ());
    }

    static int outside(DeploymentSnapshot snapshot, DeploymentRange range) {
        int result = 0;
        var a = range.first();
        var b = range.second();
        for (var point : snapshot.points()) {
            var pos = point.pos();
            // Match AreaData's half-open geometry. A legacy dimension mismatch has its own diagnostic.
            if (outside(pos.getX(), a.getX(), b.getX())
                    || outside(pos.getY(), a.getY(), b.getY()) || outside(pos.getZ(), a.getZ(), b.getZ())) result++;
        }
        return result;
    }

    static boolean outside(int n, int a, int b) { return n < Math.min(a, b) || n >= Math.max(a, b); }
}
