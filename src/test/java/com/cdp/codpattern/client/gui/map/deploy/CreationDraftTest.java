package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.verification.MainOnlyVerificationBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public final class CreationDraftTest {
    private static final UUID ACCOUNT = UUID.randomUUID(), WORLD = UUID.randomUUID();
    private static final String FTL = "frontline", TDM = "teamdeathmatch";
    private static final String SERVER = "example.invalid", DIMENSION = "minecraft:overworld";
    private static final AtomicLong NOW = new AtomicLong();

    public static void main(String[] args) throws IOException {
        MainOnlyVerificationBootstrap.install();
        Path sandbox = Files.createTempDirectory("cdp-draft-test-");
        try {
            exercise(sandbox.resolve("creation"));
            var root = sandbox.resolve("pending");
            var sent = store(root).creation(FTL);
            sent.name("北港");
            sent.pick(hit(4, 60, 4));
            sent.pick(hit(8, 65, 8));
            UUID op = UUID.randomUUID();
            var digest = com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.digest(sent.data());
            check(sent.submitted(op, digest), "persist operation before sending");
            check(!sent.submitted(UUID.randomUUID(), digest), "pending operation cannot be replaced");
            var recovered = store(root).creation(FTL);
            check(op.equals(recovered.operation()) && digest.equals(recovered.digest())
                    && "北港".equals(recovered.target()), "recover operation without a session token");
            check(recovered.submitted(null, null), "persist terminal failure");
            check(store(root).creation(FTL).operation() == null, "confirmed terminal failure can be edited");
            failedSubmission(sandbox.resolve("unsent"));
            fallback(sandbox.resolve("blocked"));
            reject(sandbox.resolve("corrupt"));
            System.out.println("PASS creation: picks, raw inputs, recovery, scope, coalescing, conflict and safe failure");
        } finally {
            try (var files = Files.walk(sandbox)) {
                for (var item : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(item);
            }
        }
    }

    private static DraftStore store(Path root) {
        return new DraftStore(root, ACCOUNT, SERVER, WORLD, DIMENSION, NOW::get);
    }

    private static Hit hit(int x, int y, int z) {
        var pos = new BlockPos(x, y, z);
        return new Hit(pos.getCenter().add(-2, 0, 0), new Vec3(1, 0, 0), pos, Direction.WEST, "");
    }

    private static void exercise(Path root) throws IOException {
        var store = store(root);
        var draft = store.creation(FTL);
        check(!draft.dirty() && !draft.pending() && draft.next() == 1 && draft.flush()
                && Files.notExists(root), "opening a mode must not touch disk");
        var a = hit(-1, 2, 3);
        var b = hit(6, 2, 9);
        var invalid = new Hit(a.origin(), a.direction(), a.block(), a.face(), "fluid");
        check(!draft.pick(invalid) && !draft.move(0, a) && !draft.dirty(), "invalid hit");
        draft.name("  待定../地图 ");
        draft.next(2);
        check(draft.pick(b) && draft.next() == 1, "B first");
        draft.heights("-", "");
        check(draft.flush() && draft.dirty() && !draft.pending(), "save unfinished input");
        var fresh = store(root).creation(FTL);
        check(fresh.restored() && fresh.id().equals(draft.id()) && fresh.name().equals(draft.name())
                && fresh.data().first() == null && fresh.data().second().equals(b)
                && fresh.minY().equals("-") && fresh.validate().equals("invalid_height"), "exact resume");
        check(fresh.pick(a) && fresh.next() == 0 && !fresh.pick(b), "lock after both hits");
        fresh.useCorners();
        check(fresh.validate().equals("zero_y"), "flat region needs height");
        fresh.heights("2147483648", "5");
        check(fresh.validate().equals("invalid_height") && fresh.data().a().equals(a.block()), "overflow");
        fresh.heights("-5", "8");
        check(fresh.validate().isEmpty() && fresh.data().a().getY() == -5 && fresh.data().b().getY() == 8
                && fresh.data().first().equals(a) && fresh.data().second().equals(b), "height retains raw hit");
        fresh.next(1);
        check(fresh.pick(hit(3, 4, 5)) && fresh.next() == 0 && fresh.data().second().equals(b), "repick A");
        Path file;
        try (var files = Files.list(root)) {
            file = files.findFirst().orElseThrow();
        }
        String previous = Files.readString(file);
        check(file.getFileName().toString().matches("[a-f0-9]{64}\\.draft") && !previous.contains(SERVER)
                && !previous.contains(ACCOUNT.toString()) && !previous.contains(WORLD.toString()), "opaque key");
        long start = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            NOW.addAndGet(10);
            check(fresh.move(2, hit(i, 11, 5)), "continuous drag");
            fresh.tick();
        }
        long edit = System.nanoTime() - start;
        check(fresh.pending() && Files.readString(file).equals(previous), "no immediate writes while dragging");
        NOW.addAndGet(1000);
        start = System.nanoTime();
        fresh.tick();
        long save = System.nanoTime() - start;
        check(!fresh.pending() && store(root).creation(FTL).data().second().equals(hit(99, 11, 5)), "coalesced write");
        System.out.printf("100 corner moves %.3f ms, single draft update %.3f ms, %d bytes%n",
                edit / 1e6, save / 1e6, Files.size(file));
        check(store.hasCreation(FTL) && !store.hasCreation(TDM), "mode isolation");
        check(!new DraftStore(root, UUID.randomUUID(), SERVER, WORLD, DIMENSION, NOW::get).hasCreation(FTL)
                && !new DraftStore(root, ACCOUNT, SERVER, UUID.randomUUID(), DIMENSION, NOW::get).hasCreation(FTL)
                && !new DraftStore(root, ACCOUNT, SERVER, WORLD, "other:world", NOW::get).hasCreation(FTL)
                && !new DraftStore(root, ACCOUNT, "other", WORLD, DIMENSION, NOW::get).hasCreation(FTL), "identity isolation");
        var other = store.creation(TDM);
        other.name(draft.name());
        check(other.flush() && !other.id().equals(draft.id()), "independent ID");
        fresh.reset();
        check(fresh.next() == 1 && fresh.data().a() == null && fresh.data().b() == null
                && !fresh.name().isEmpty(), "reset only selection");
        check(fresh.discard() && !store.hasCreation(FTL) && store.hasCreation(TDM), "discard only one draft");
        check(!store.creation(FTL).id().equals(fresh.id()), "new draft gets a fresh ID");
    }

    private static void failedSubmission(Path root) throws IOException {
        Files.writeString(root, "occupied");
        var draft = store(root).creation(FTL);
        draft.name("未发送");
        draft.pick(hit(1, 60, 1));
        draft.pick(hit(5, 70, 5));
        var digest = com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.digest(draft.data());
        check(!draft.submitted(UUID.randomUUID(), digest) && draft.operation() == null && draft.memoryOnly(),
                "creation cannot be sent on local persistence failure");
        var retry = store(root).creation(FTL);
        check(retry.data().equals(draft.data()) && retry.operation() == null && retry.digest() == null
                && retry.target() == null && Files.readString(root).equals("occupied"), "no phantom pending receipt");
        Files.delete(root);
        var op = UUID.randomUUID();
        check(retry.submitted(op, digest) && !retry.memoryOnly() && op.equals(store(root).creation(FTL).operation()),
                "retry persists fresh operation");
    }

    private static void fallback(Path root) throws IOException {
        Files.writeString(root, "occupied");
        var draft = store(root).creation(TDM);
        draft.name("未完成");
        check(!draft.flush() && draft.memoryOnly() && Files.readString(root).equals("occupied"), "write failure");
        var retry = store(root).creation(TDM);
        check(retry.memoryOnly() && retry.name().equals(draft.name()) && retry.id().equals(draft.id()), "in-memory retry");
        Files.delete(root);
        check(retry.flush() && !retry.memoryOnly() && store(root).creation(TDM).restored(), "retry after recovery");
    }

    private static void reject(Path root) throws IOException {
        var first = store(root).creation(FTL);
        first.name("甲");
        check(first.flush(), "first flush");
        var other = store(root).creation(FTL);
        first.name("乙");
        check(first.flush(), "newer flush");
        Path file;
        try (var files = Files.list(root)) {
            file = files.findFirst().orElseThrow();
        }
        byte[] before = Files.readAllBytes(file);
        other.name("丙");
        check(!other.flush() && other.memoryOnly() && Arrays.equals(before, Files.readAllBytes(file)), "stale overwrite");
        check(!other.discard() && store(root).creation(FTL).name().equals("乙"), "discard cannot hide newer file");
        Path corrupt = root.resolve("other");
        Files.createDirectory(corrupt);
        Path target = corrupt.resolve(file.getFileName());
        Files.writeString(target, "{");
        var invalid = store(corrupt).creation(FTL);
        invalid.name("丁");
        check(invalid.memoryOnly() && !invalid.restored() && !invalid.flush()
                && Files.readString(target).equals("{"), "corrupt file preserved");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
