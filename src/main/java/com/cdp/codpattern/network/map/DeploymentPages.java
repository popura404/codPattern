package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;
import static com.cdp.codpattern.network.map.DeploymentPayload.*;

/** Bounded single-frame requests. Server replies echo neither user-defined file paths nor arbitrary payloads. */
public final class DeploymentPages {
    private DeploymentPages() {}
    public record Open(String mode, ResourceLocation action, RoomId room, String revision, String element) {}
    public record Target(UUID page, RoomId room, boolean inside) {}
    public record Pick(UUID page, UUID target, Hit hit) {}
    public record Stop(UUID page, UUID target) {}

    public static byte[] encode(Open open) {
        return pack(2048, b -> {
            b.writeUtf(open.mode(), 128);
            b.writeUtf(open.action().toString(), 128);
            b.writeBoolean(open.room() != null);
            if (open.room() != null) b.writeUtf(open.room().mapName(), 128);
            b.writeUtf(open.revision(), 128);
            b.writeUtf(open.element(), 128);
        });
    }

    public static Open open(byte[] body) {
        return unpack(body, 2048, b -> {
            var mode = b.readUtf(128);
            var raw = b.readUtf(128);
            var id = ResourceLocation.tryParse(raw);
            if (id == null || !id.toString().equals(raw)) throw new IllegalArgumentException("Invalid action");
            var room = b.readBoolean() ? RoomId.of(mode, b.readUtf(128)) : null;
            return new Open(mode, id, room, b.readUtf(128), b.readUtf(128));
        });
    }

    public static byte[] encode(UUID id) { return pack(16, b -> b.writeUUID(id)); }
    public static UUID id(byte[] body) { return unpack(body, 16, b -> b.readUUID()); }

    public static byte[] encode(Target target) {
        return pack(1024, b -> {
            b.writeUUID(target.page());
            MapAdminData.writeRoom(b, target.room());
            b.writeBoolean(target.inside());
        });
    }

    public static Target target(byte[] body) {
        return unpack(body, 1024, b -> new Target(b.readUUID(), MapAdminData.readRoom(b), b.readBoolean()));
    }

    public static byte[] encode(Pick pick) {
        return pack(128, b -> {
            b.writeUUID(pick.page());
            b.writeUUID(pick.target());
            DeploymentWire.writeHit(b, pick.hit());
        });
    }

    public static Pick pick(byte[] body) {
        return unpack(body, 128, b -> new Pick(b.readUUID(), b.readUUID(), DeploymentWire.readHit(b)));
    }

    public static byte[] encode(Stop stop) {
        return pack(32, b -> { b.writeUUID(stop.page()); b.writeUUID(stop.target()); });
    }

    public static Stop stop(byte[] body) { return unpack(body, 32, b -> new Stop(b.readUUID(), b.readUUID())); }
}
