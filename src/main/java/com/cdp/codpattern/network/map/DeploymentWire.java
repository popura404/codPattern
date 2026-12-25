package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

final class DeploymentWire {
    private DeploymentWire() {}

    static void writeHit(FriendlyByteBuf buf, Hit hit) {
        if (!hit.valid()) throw new IllegalArgumentException("Missing surface");
        writeVector(buf, hit.origin());
        writeVector(buf, hit.direction());
        buf.writeBlockPos(hit.block());
        buf.writeEnum(hit.face());
    }

    static Hit readHit(FriendlyByteBuf buf) {
        var origin = vector(buf);
        var direction = vector(buf);
        if (Math.abs(direction.lengthSqr() - 1) > 1e-5) throw new IllegalArgumentException("Invalid ray");
        return new Hit(origin, direction, buf.readBlockPos(), buf.readEnum(Direction.class), "");
    }

    private static void writeVector(FriendlyByteBuf buf, Vec3 v) {
        buf.writeDouble(v.x);
        buf.writeDouble(v.y);
        buf.writeDouble(v.z);
    }

    private static Vec3 vector(FriendlyByteBuf buf) {
        var v = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        if (!Double.isFinite(v.lengthSqr())) throw new IllegalArgumentException("Invalid vector");
        return v;
    }
}
