package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.CreateDeployment;
import com.cdp.codpattern.network.map.DeploymentReceipt;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

public final class CreationWireTest {
    public static void main(String[] args) {
        com.cdp.codpattern.verification.MainOnlyVerificationBootstrap.install();
        var a = hit(12, -4);
        var b = hit(10, -9);
        var data = new DeploymentCreation("frontline", "桥", a, b, 40, 70);
        check(data.validate().isEmpty() && data.a().equals(new BlockPos(12, 40, -4)));
        check(new DeploymentCreation("frontline", "桥", a, b, null, null).validate().equals("zero_y"));
        for (var name : new String[] {" ", "abc\n", "a".repeat(65), "桥".repeat(34)})
            check(new DeploymentCreation("frontline", name, a, b, 4, 7).validate().equals("bad_name"));
        var id = UUID.randomUUID();
        var token = UUID.randomUUID();
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var request = new CreateDeployment(token, id, 17L, data);
            request.encode(wire);
            int size = wire.readableBytes();
            check(request.equals(CreateDeployment.decode(wire)));
            var applied = new DeploymentResult(RoomId.of(data.mode(), data.name()), "new", "");
            var receipt = new DeploymentReceipt(token, id, applied);
            receipt.encode(wire);
            System.out.println("creation " + size + " B, receipt " + wire.readableBytes() + " B");
            check(receipt.equals(DeploymentReceipt.decode(wire)));
            var ledger = new DeploymentWrites();
            check(ledger.apply(id, data, true, () -> applied).success());
            check(ledger.apply(id, data, false, () -> { throw new AssertionError(); }).equals(applied));
            check(ledger.apply(id, a, true, () -> applied).error().equals("replay"));
            check(ledger.apply(token, data, false, () -> applied).error().equals("stale"));
        } finally {
            wire.release();
        }
    }

    private static Hit hit(int x, int z) {
        return new Hit(new Vec3(x, 75, z), new Vec3(0, -1, 0), new BlockPos(x, 60, z), Direction.UP, "");
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
