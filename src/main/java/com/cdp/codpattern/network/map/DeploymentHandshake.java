package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProvider;
import net.minecraft.network.FriendlyByteBuf;
import java.util.*;

public final class DeploymentHandshake {
    public static final int MINOR = 2;
    public record Capability(String mode, String fingerprint, Set<Access> access) {
        public Capability { access = Set.copyOf(access); }
    }
    public static final int MAX = 64 * 1024;
    private DeploymentHandshake() {}

    /** Page declarations are negotiated too. The persisted map fingerprint remains descriptor-only. */
    public static String fingerprint(DeploymentProvider provider) {
        var descriptor = provider.descriptor().fingerprint();
        if (provider.contentActions().isEmpty()) return descriptor;
        var values = new ArrayList<Object>();
        values.add(descriptor);
        for (var a : provider.contentActions())
            Collections.addAll(values, a.id().toString(), a.translation(), a.scope(), a.access(), a.layer(), a.picking());
        return com.google.common.hash.Hashing.sha256().hashString(new com.google.gson.Gson().toJson(values),
                java.nio.charset.StandardCharsets.UTF_8).toString();
    }

    public static byte[] encode(List<Capability> modes) {
        if (modes.size() > 128) throw new IllegalArgumentException("Too many providers");
        return DeploymentPayload.pack(MAX, buf -> {
            buf.writeVarInt(MINOR);
            buf.writeVarInt(8192);
            buf.writeVarInt(4 << 20);
            buf.writeVarInt(2 << 20);
            buf.writeVarInt(modes.size());
            for (var mode : modes) {
                buf.writeUtf(mode.mode(), 128);
                buf.writeUtf(mode.fingerprint(), 64);
                buf.writeVarInt(mode.access().size());
                mode.access().stream().sorted().forEach(a -> buf.writeUtf(a.name(), 12));
            }
        });
    }

    public static Map<String, Capability> decode(byte[] bytes) {
        return DeploymentPayload.unpack(bytes, MAX, DeploymentHandshake::read);
    }

    private static Map<String, Capability> read(FriendlyByteBuf buf) {
        if (buf.readVarInt() != MINOR || buf.readVarInt() != 8192 || buf.readVarInt() != 4 << 20
                || buf.readVarInt() != 2 << 20) throw new IllegalArgumentException("Unsupported deployment limits");
        int size = buf.readVarInt();
        if (size < 0 || size > 128) throw new IllegalArgumentException("Too many providers");
        Map<String, Capability> result = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
            var mode = buf.readUtf(128);
            var fingerprint = buf.readUtf(64);
            var access = EnumSet.noneOf(Access.class);
            int n = buf.readVarInt();
            if (n < 0 || n > Access.values().length) throw new IllegalArgumentException("Invalid permissions");
            for (int j = 0; j < n; j++)
                if (!access.add(Access.valueOf(buf.readUtf(12)))) throw new IllegalArgumentException("Duplicate access");
            if (result.put(mode, new Capability(mode, fingerprint, access)) != null)
                throw new IllegalArgumentException("Duplicate mode");
        }
        return Map.copyOf(result);
    }
}
