package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Local storage. No grant, player reference, server address or user-supplied path is saved. */
public final class DraftStore {
    private static final Gson JSON = new Gson();
    private static final int VERSION = 1;
    private record Envelope(int version, String target, String checksum, String payload) {}
    private record Recovery(Object value, String expected, boolean blocked) {}
    // Only unsuccessful writes survive closing a screen in memory.
    private static final Map<Path, Recovery> RECOVERY = new ConcurrentHashMap<>();
    // An unencodable element history is larger than a normal failed write. Retain only
    // the four most recent targets, independent of ordinary drafts and their disk files.
    private static final Map<Path, Recovery> UNENCODED = java.util.Collections.synchronizedMap(
            new LinkedHashMap<>(4, .75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<Path, Recovery> entry) {
                    return size() > 4;
                }
            });
    // Two screens may still have background writes in flight for the same account and room.
    // Stripe by path to make the compare-and-replace indivisible without retaining closed drafts.
    private static final Object[] LOCKS = java.util.stream.IntStream.range(0,32)
            .mapToObj(ignored -> new Object()).toArray();
    private final Path root;
    private final String scope;
    private final LongSupplier millis;

    public static DraftStore forGrant(ToolGrant grant) {
        var mc = Minecraft.getInstance();
        var local = mc.getSingleplayerServer();
        var remote = mc.getCurrentServer();
        String server = local != null
                ? "local:" + local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                : remote != null ? "server:" + remote.ip : "connection:" + mc.getConnection().getConnection().getRemoteAddress();
        return new DraftStore(mc.gameDirectory.toPath().resolve("codpattern/drafts"),
                mc.player.getUUID(), server, grant.world(), grant.dimension(), net.minecraft.Util::getMillis);
    }

    DraftStore(Path root, UUID account, String server, UUID world, String dimension, LongSupplier millis) {
        this.root = root.toAbsolutePath().normalize();
        this.scope = digest(JSON.toJson(new String[]{account.toString(), Objects.requireNonNull(server),
                world.toString(), Objects.requireNonNull(dimension)}));
        this.millis = millis;
    }

    public CreationDraft creation(String mode) {
        return new CreationDraft(mode, slot("create", mode), millis);
    }

    public PointDraft points(DeploymentSnapshot baseline) {
        var room = baseline.room();
        return new PointDraft(baseline, slot("points", room.gameType(), room.mapName()), millis);
    }

    long now() { return millis.getAsLong(); }

    Slot elements(com.cdp.codpattern.app.match.deployment.api.DeploymentView baseline) {
        var room = baseline.room();
        return slot("elements", "2", baseline.dimension(), room.gameType(), room.mapName());
    }

    public boolean hasCreation(String mode) {
        var slot = slot("create", mode);
        var saved = RECOVERY.get(slot.path);
        return saved != null ? saved.value != null : Files.isRegularFile(slot.path, LinkOption.NOFOLLOW_LINKS);
    }

    Slot slot(String... target) {
        String key = digest(scope + JSON.toJson(target));
        return new Slot(root.resolve(key + ".draft"), key);
    }

    static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** One scope and target, from opening the draft to discarding it or closing the screen. */
    static final class Slot {
        private final Path path;
        private final String key;
        private String expected;
        private boolean blocked;
        private int maxBytes;

        private Slot(Path path, String key) {
            this.path = path;
            this.key = key;
        }

        boolean memoryOnly() { return blocked || RECOVERY.containsKey(path) || UNENCODED.containsKey(path); }

        void retainUnencoded(Object snapshot) {
            synchronized (LOCKS[path.hashCode() & (LOCKS.length - 1)]) {
                UNENCODED.put(path, new Recovery(snapshot, expected, blocked));
            }
        }

        <T> T unencoded(Class<T> type, int limit) {
            var recovery = UNENCODED.get(path);
            if (recovery == null) return null;
            // A later retry must still compare against the original disk revision.
            maxBytes = limit;
            expected = recovery.expected;
            blocked = recovery.blocked;
            return type.cast(recovery.value);
        }

        void reject() { blocked = true; }

        <T> T read(Class<T> type, int limit, Predicate<T> valid) {
            maxBytes = limit;
            var recovery = RECOVERY.get(path);
            if (recovery != null) {
                expected = recovery.expected;
                blocked = recovery.blocked;
                return type.cast(recovery.value);
            }
            try {
                StorageFiles.checkPath(path);
                if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null;
                verifySize();
                var envelope = JSON.fromJson(Files.readString(path), Envelope.class);
                if (envelope.version == VERSION && key.equals(envelope.target)
                        && digest(envelope.payload).equals(envelope.checksum)) {
                    T value = JSON.fromJson(envelope.payload, type);
                    if (valid.test(value)) {
                        expected = envelope.checksum;
                        return value;
                    }
                }
            } catch (IOException | RuntimeException invalid) {
                // Leave unreadable, damaged, foreign or newer files untouched.
            }
            blocked = true;
            return null;
        }

        private void verifySize() throws IOException {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > maxBytes)
                throw new IOException("Invalid local draft");
        }

        /** Null removes only this target. Never replace a newer file opened by another instance. */
        boolean save(Object value) {
            synchronized (LOCKS[path.hashCode() & (LOCKS.length - 1)]) {
                boolean saved = saveLocked(value);
                // An encoded successor now lives on disk or in RECOVERY, or was discarded.
                UNENCODED.remove(path);
                return saved;
            }
        }

        private boolean saveLocked(Object value) {
            try {
                if (blocked) throw new IOException("Cannot replace an unreadable draft");
                StorageFiles.checkPath(path);
                if (expected != null) {
                    verifySize();
                    var prior = JSON.fromJson(Files.readString(path), Envelope.class);
                    if (prior.version != VERSION || !key.equals(prior.target) || !expected.equals(prior.checksum)
                            || !expected.equals(digest(prior.payload))) throw new IOException("Local draft changed");
                }
                if (value == null) {
                    if (expected != null) Files.delete(path);
                    expected = null;
                } else {
                    String payload = JSON.toJson(value);
                    String checksum = digest(payload);
                    String text = JSON.toJson(new Envelope(VERSION, key, checksum, payload));
                    if (text.getBytes(StandardCharsets.UTF_8).length > maxBytes) throw new IOException("Draft too large");
                    if (expected == null) StorageFiles.create(path, text);
                    else StorageFiles.write(path, text);
                    expected = checksum;
                }
                RECOVERY.remove(path);
                return true;
            } catch (IOException | RuntimeException failure) {
                // Discarding a stale draft must not hide the newer file on the next open.
                if (value == null) RECOVERY.remove(path);
                else RECOVERY.put(path, new Recovery(value, expected, blocked));
                return false;
            }
        }
    }

    /** Stable primitives instead of reflected Minecraft fields, whose names change in production. */
    record Surface(double ox, double oy, double oz, double dx, double dy, double dz,
                   int x, int y, int z, String face) {
        static Surface from(Hit hit) {
            if (hit == null) return null;
            var o = hit.origin();
            var d = hit.direction();
            var p = hit.block();
            return new Surface(o.x, o.y, o.z, d.x, d.y, d.z, p.getX(), p.getY(), p.getZ(), hit.face().getName());
        }

        Hit hit() {
            var origin = new Vec3(ox, oy, oz);
            var direction = new Vec3(dx, dy, dz);
            var side = Direction.byName(face);
            if (side == null || !Double.isFinite(origin.lengthSqr()) || !Double.isFinite(direction.lengthSqr())
                    || Math.abs(direction.lengthSqr() - 1) > 1e-5 || Math.abs((long) x) > Level.MAX_LEVEL_SIZE
                    || Math.abs((long) z) > Level.MAX_LEVEL_SIZE || !representableY(y))
                throw new IllegalArgumentException("Invalid saved surface");
            return new Hit(origin, direction, new BlockPos(x, y, z), side, "");
        }

        static boolean representableY(int y) { return BlockPos.getY(BlockPos.asLong(0, y, 0)) == y; }
    }
}
