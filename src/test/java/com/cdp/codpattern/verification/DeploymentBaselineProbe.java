package com.cdp.codpattern.verification;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.adapter.forge.network.DeploymentChannel;
import com.cdp.codpattern.app.match.deployment.*;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.*;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Run in its own JVM. This exercises Forge with embedded Netty connections, not a TCP login. */
public final class DeploymentBaselineProbe {
    private static final UUID SESSION = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
    private static final UUID OPERATION = new UUID(0, 7);
    private static final RoomId ROOM = RoomId.of("teamdeathmatch", "北港");
    private static final String DIMENSION = "minecraft:overworld";

    private DeploymentBaselineProbe() {}

    public static void main(String[] args) throws Exception {
        // A plain JavaExec does not run the Forge no-arg constructor transformer.
        new NetworkEvent(() -> null).getListenerList();
        new NetworkEvent.GatherLoginPayloadsEvent(List.of(), false).getListenerList();
        ModNetworkChannel.register();
        optionalChannel();
        checkRegistry();
        legacyTools();
        var digest = MessageDigest.getInstance("SHA-256");
        for (var type : List.of(ToolSource.class, ToolKind.class, SpawnPointKind.class, MapToolRequest.Action.class,
                MapAdminRequestPacket.Operation.class, MapAdminResponsePacket.Code.class)) {
            String enums = Arrays.toString(type.getEnumConstants());
            System.out.println(type.getName() + " " + enums);
            digest.update(enums.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        var first = hit(0, 64, -3);
        var second = hit(12, 72, 7);
        var point = new DeploymentSnapshot.Point(0, "kortac", SpawnPointKind.DYNAMIC_CANDIDATE, DIMENSION,
                new BlockPos(3, 65, -1), 12.5f, -3.5f);
        var snapshot = new DeploymentSnapshot(ROOM, "r1", DIMENSION, first.block(), second.block(),
                List.of("kortac"), List.of(point), "", true);
        var change = new DeploymentChangeSet(ROOM, "r1", List.of(new DeploymentChangeSet.Layer(
                point.team(), point.kind(), List.of(new DeploymentChangeSet.Entry(point, null)))));
        var request = MapAdminRequestPacket.detail(SESSION, 123, ROOM);
        sample(digest, new OpenMapManagementScreenS2CPacket(), OpenMapManagementScreenS2CPacket::decode);
        sample(digest, request, MapAdminRequestPacket::decode);
        sample(digest, MapAdminResponsePacket.status(request, MapAdminResponsePacket.Code.STALE, "stale"),
                MapAdminResponsePacket::decode);
        sample(digest, new MapToolRequest(MapToolRequest.Action.READ, SESSION, 128, ToolKind.DEPLOYMENT,
                ToolSource.OFF_HAND, ROOM), MapToolRequest::decode);
        sample(digest, new MapToolReply(SESSION, 128, new ToolGrant(SESSION, ToolKind.DEPLOYMENT,
                ToolSource.OFF_HAND, DIMENSION, OPERATION), ""), MapToolReply::decode);
        sample(digest, DeploymentPage.split(SESSION, 128, snapshot).get(0), DeploymentPage::decode);
        sample(digest, new CreateDeployment(SESSION, OPERATION, 129, new DeploymentCreation(
                ROOM.gameType(), ROOM.mapName(), first, second, -64, 200)), CreateDeployment::decode);
        sample(digest, new DeploymentReceipt(SESSION, OPERATION, new DeploymentResult(ROOM, "r2", "")),
                DeploymentReceipt::decode);
        sample(digest, DeploymentUpload.split(SESSION, OPERATION, 130, change).get(0), DeploymentUpload::decode);
        sample(digest, new LegacyToolBinding(SESSION, 131, ROOM, "r1", point.team(), point.kind()),
                LegacyToolBinding::decode);
        String sha = HexFormat.of().formatHex(digest.digest());
        System.out.println("V1 protocol 26 samples sha256=" + sha);
        check(sha.equals("d6931c1da169e77459cba153e205d1fa8a197f2964dc4e16c4f970a8570f3b2c"),
                "V1 packet id, bytes or enum order changed");
    }

    @SuppressWarnings("unchecked")
    private static void checkRegistry() throws Exception {
        // The same registry checks used by the FML login handler, including all other negotiated channels.
        var versions = NetworkRegistry.class.getDeclaredMethod("buildChannelVersions");
        versions.setAccessible(true);
        var channels = (Map<ResourceLocation, String>) versions.invoke(null);
        var old = new HashMap<>(channels);
        check("26".equals(old.get(ResourceLocation.fromNamespaceAndPath("codpattern", "main"))), "main protocol");
        check("2".equals(old.remove(ResourceLocation.fromNamespaceAndPath("codpattern", "deployment_v2"))),
                "optional protocol");
        var other = new HashMap<>(old);
        other.put(ResourceLocation.fromNamespaceAndPath("codpattern", "deployment_v2"), "1");
        for (String name : List.of("validateClientChannels", "validateServerChannels")) {
            var validate = NetworkRegistry.class.getDeclaredMethod(name, Map.class);
            validate.setAccessible(true);
            check(Map.of().equals(validate.invoke(null, old)), name + " missing optional channel");
            check(Map.of().equals(validate.invoke(null, channels)), name + " matching optional channel");
            check(Map.of().equals(validate.invoke(null, other)), name + " incompatible optional channel");
            System.out.println(name + " accepted absent, matching and incompatible optional channels");
        }
    }

    // Same literal data as LegacyMapToolGameTests, which also exercises ItemStack loading inside Forge.
    private static void legacyTools() {
        var tag = new CompoundTag();
        var a = new BlockPos(12, 70, -3);
        var b = new BlockPos(-10, -32, -50);
        tag.putString("SelectedType", "cdptdm");
        tag.putString("DraftMapName", "北港");
        tag.putLong("BlockPos1", a.asLong());
        tag.putLong("BlockPos2", b.asLong());
        tag.putString("UnknownToolField", "keep");
        legacyStack("map_creator_tool", tag);
        tag.putString("SelectedType", "cdptacticaltdm");
        tag.putString("SelectedMap", "北港");
        tag.putString("SelectedTeam", "nondefault-team");
        tag.putString("SelectedSpawnPointKind", "DYNAMIC_CANDIDATE");
        tag.putString("SelectedEditMode", "POINT");
        tag.putLong("SelectedAreaPos1", a.asLong());
        tag.putLong("SelectedAreaPos2", b.asLong());
        legacyStack("spawn_point_tool", tag);
    }

    private static void legacyStack(String id, CompoundTag tag) {
        var data = new CompoundTag();
        data.putString("id", "codpattern:" + id);
        data.putByte("Count", (byte) 1);
        data.put("tag", tag.copy());
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeNbt(data);
            System.out.printf("V1 %s NBT %s%n", id, ByteBufUtil.hexDump(buf));
            check(data.equals(buf.readNbt()) && !buf.isReadable(), "legacy NBT " + id);
        } finally {
            buf.release();
        }
    }

    private static DeploymentPicking.Hit hit(int x, int y, int z) {
        return new DeploymentPicking.Hit(new Vec3(x + .5, y + 2, z + .5),
                new Vec3(0, -1, 0), new BlockPos(x, y, z), Direction.UP, "");
    }

    private static <T> void sample(MessageDigest digest, T message, Function<FriendlyByteBuf, T> decode) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ModNetworkChannel.channel().encodeMessage(message, buf);
            byte[] bytes = ByteBufUtil.getBytes(buf);
            int id = buf.readVarInt();
            T decoded = decode.apply(buf);
            check(!buf.isReadable(), "trailing sample bytes");
            buf.clear();
            ModNetworkChannel.channel().encodeMessage(decoded, buf);
            check(Arrays.equals(bytes, ByteBufUtil.getBytes(buf)), "wire round trip");
            digest.update(bytes);
            System.out.printf("V1 %d %s %s%n", id, message.getClass().getSimpleName(), HexFormat.of().formatHex(bytes));
        } finally {
            buf.release();
        }
    }

    private static void optionalChannel() throws Exception {
        var key = ResourceLocation.fromNamespaceAndPath("codpattern", "deployment_v2");
        // Populate the same connection metadata as the Forge login handler, in the test JVM only.
        var append = NetworkHooks.class.getDeclaredMethod("appendConnectionData", Connection.class, Map.class, Map.class);
        append.setAccessible(true);
        for (var flow : PacketFlow.values()) {
            for (String version : List.of("", "1", "2", "3")) {
                var netty = new EmbeddedChannel();
                try {
                    var connection = new Connection(flow) {
                        @Override public Channel channel() { return netty; }
                    };
                    check(!DeploymentChannel.present(connection), "unnegotiated remote");
                    append.invoke(null, connection, Map.of(), version.isEmpty() ? Map.of() : Map.of(key, version));
                    boolean present = DeploymentChannel.present(connection);
                    check(present == "2".equals(version), "wrong remote presence for " + flow);
                    if (!present) {
                        var frame = DeploymentFrame.split(SESSION, OPERATION, 1, "catalog", new byte[0]).get(0);
                        check(!DeploymentChannel.send(connection, frame) && netty.outboundMessages().isEmpty(),
                                "sent V2 data to unavailable remote");
                    }
                    System.out.printf("Forge embedded %s version=%s enabled=%s%n", flow, version, present);
                } finally {
                    netty.finishAndReleaseAll();
                }
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
