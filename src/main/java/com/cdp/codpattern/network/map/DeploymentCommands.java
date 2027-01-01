package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentCreation;
import com.cdp.codpattern.app.match.model.RoomId;
import static com.cdp.codpattern.network.map.DeploymentPayload.*;

/** Command bodies are canonical and independent of the connection, token and delivery attempt. */
public final class DeploymentCommands {
    private DeploymentCommands() {}
    public record Feet(java.util.UUID proof, net.minecraft.core.BlockPos position) {}
    public static String digest(com.cdp.codpattern.app.match.deployment.api.DeploymentDelta delta) {
        return DeploymentFrame.digest(DeploymentDeltaWire.encode(delta));
    }
    public static String digest(DeploymentCreation request) {
        return DeploymentFrame.digest(create(request));
    }

    public record Status(RoomId room, String digest, boolean creation) {}
    public record Detail(RoomId room, String revision) {}

    public static byte[] create(DeploymentCreation d) {
        return pack(1024, b -> {
            b.writeUtf(d.mode(), 128);
            b.writeUtf(d.name().trim(), 64);
            DeploymentWire.writeHit(b, d.first());
            DeploymentWire.writeHit(b, d.second());
            if ((d.minY() == null) != (d.maxY() == null)) throw new IllegalArgumentException("Missing height");
            b.writeBoolean(d.minY() != null);
            if (d.minY() != null) {
                b.writeInt(d.minY());
                b.writeInt(d.maxY());
            }
        });
    }

    public static DeploymentCreation creation(byte[] body) {
        return unpack(body, 1024, b -> {
            String mode = b.readUtf(128);
            String name = b.readUtf(64);
            var first = DeploymentWire.readHit(b);
            var second = DeploymentWire.readHit(b);
            boolean adjusted = b.readBoolean();
            return new DeploymentCreation(mode, name, first, second, adjusted ? b.readInt() : null,
                    adjusted ? b.readInt() : null);
        });
    }

    public static byte[] query(RoomId room, String revision) {
        return pack(1536, b -> {
            MapAdminData.writeRoom(b, room);
            b.writeUtf(revision, 128);
        });
    }
    public static Detail detail(byte[] bytes) {
        return unpack(bytes, 1536, b -> new Detail(MapAdminData.readRoom(b), b.readUtf(128)));
    }
    public static byte[] query(Status status) {
        return pack(1536, b -> {
            MapAdminData.writeRoom(b, status.room());
            b.writeUtf(status.digest(), 64);
            b.writeBoolean(status.creation());
        });
    }
    public static Status status(byte[] bytes) {
        return unpack(bytes, 1536, b -> new Status(MapAdminData.readRoom(b), b.readUtf(64), b.readBoolean()));
    }
}
