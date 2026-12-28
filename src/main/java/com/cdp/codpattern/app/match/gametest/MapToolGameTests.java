package com.cdp.codpattern.app.match.gametest;

import com.cdp.codpattern.app.match.management.MapManagementService;
import com.cdp.codpattern.app.match.deployment.DeploymentSessionService;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.network.map.MapToolRequest;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.mojang.authlib.GameProfile;
import com.phasetranscrystal.fpsmatch.common.item.FPSMItemRegister;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorTool;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorToolModes;
import com.phasetranscrystal.fpsmatch.common.item.SpawnPointTool;
import com.phasetranscrystal.fpsmatch.common.item.tool.MapToolItem;
import com.phasetranscrystal.fpsmatch.common.packet.MapCreatorToolActionC2SPacket;
import com.phasetranscrystal.fpsmatch.common.packet.OpenMapCreatorToolScreenS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.SpawnPointToolActionC2SPacket;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class MapToolGameTests {
    private MapToolGameTests() { }

    @GameTest(template = "empty", batch = "map_tools", timeoutTicks = 100)
    public static void commandTreeKeepsAdministrationAndRemovesToolEditing(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var root = server.getCommands().getDispatcher().getRoot();
        var cdp = root.getChild("cdp");
        var map = cdp.getChild("map");
        helper.assertTrue(map.getChild("create") == null && map.getChild("spawn") == null && map.getChild("area") == null,
                "map creation and point/area editing are available through tools only");
        for (String retained : List.of("list", "delete", "endtp", "migrate")) {
            helper.assertTrue(map.getChild(retained) != null, "retained map command: " + retained);
        }
        helper.assertTrue(map.getChild("endtp").getChild("show") != null
                && map.getChild("endtp").getChild("set") != null, "both end-point commands remain registered");
        helper.assertTrue(map.getChild("migrate").getChild("check") != null
                && map.getChild("migrate").getChild("confirm") != null, "migration commands remain registered");
        helper.assertTrue(cdp.getChild("mode").getChild("debug") != null
                && root.getChild("roomforceend") != null, "debug and force-end commands remain registered");
        for (String retained : List.of("test", "screen", "update", "distribute")) {
            helper.assertTrue(cdp.getChild(retained) != null, "retained utility command: " + retained);
        }
        var source = server.createCommandSourceStack();
        helper.assertTrue(!map.canUse(source.withPermission(1)) && map.canUse(source.withPermission(2)),
                "map administration still requires OP2");
        helper.assertTrue(!map.getChild("endtp").canUse(source.withPermission(2))
                && map.getChild("endtp").canUse(source.withPermission(3)), "end-point commands still require OP3");
        helper.assertTrue(!map.getChild("migrate").canUse(source.withPermission(3))
                && map.getChild("migrate").canUse(source.withPermission(4)), "migration still requires OP4");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "map_tools", timeoutTicks = 100)
    public static void creatorFiltersModesAndRecoversOldDrafts(GameTestHelper helper) {
        var all = List.of("zombies", "frontline", "teamdeathmatch", "addon-mode");
        helper.assertTrue(MapCreatorToolModes.availableTypes(all).equals(List.of("teamdeathmatch", "frontline")),
                "only built-in creation modes are offered in stable order");
        helper.assertTrue(MapCreatorToolModes.availableTypes(List.of("cdptdm")).equals(List.of("frontline")),
                "legacy mode aliases remain supported");
        var stack = new ItemStack(FPSMItemRegister.MAP_CREATOR_TOOL.get());
        MapCreatorTool.setSelectedType(stack, "zombies");
        MapCreatorTool.setDraftMapName(stack, "old-draft");
        MapCreatorTool.setBlockPos(stack, MapCreatorTool.BLOCK_POS_TAG_1, new BlockPos(1, 2, 3));
        var original = stack.getTag().copy();
        var data = OpenMapCreatorToolScreenS2CPacket.fromStack(stack, all);
        helper.assertTrue(data.selectedType().equals("teamdeathmatch") && data.availableTypes().size() == 2,
                "old addon selection falls back to the first supported mode");
        helper.assertTrue(data.draftMapName().equals("old-draft") && data.pos1().equals(new BlockPos(1, 2, 3))
                && original.equals(stack.getTag()), "opening preserves draft name, coordinates and stored NBT");
        helper.assertTrue(OpenMapCreatorToolScreenS2CPacket.fromStack(stack, List.of("frontline")).selectedType().equals("frontline"),
                "a single available built-in mode is selected");
        var empty = OpenMapCreatorToolScreenS2CPacket.fromStack(stack, List.of("zombies"));
        helper.assertTrue(empty.availableTypes().isEmpty() && empty.selectedType().isEmpty(),
                "no available built-in modes means no selection");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "map_tools", timeoutTicks = 200)
    public static void creatorServerRejectsOutOfScopeRequests(GameTestHelper helper) {
        var player = player(helper, true, new ArrayList<>());
        var stack = new ItemStack(FPSMItemRegister.MAP_CREATOR_TOOL.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        MapCreatorTool.setDraftMapName(stack, "preserved");
        var original = stack.getTag().copy();
        String name = "tool-" + UUID.randomUUID().toString().substring(0, 8);
        var core = FPSMCore.getInstance();
        for (var action : MapCreatorToolActionC2SPacket.Action.values()) {
            new MapCreatorToolActionC2SPacket(action, "zombies", name, BlockPos.ZERO, new BlockPos(3, 3, 3)).process(player);
            helper.assertTrue(original.equals(stack.getTag()), "rejected addon request must not change the draft");
        }
        new MapCreatorToolActionC2SPacket(MapCreatorToolActionC2SPacket.Action.CREATE, "", name,
                BlockPos.ZERO, new BlockPos(3, 3, 3)).process(player);
        helper.assertTrue(original.equals(stack.getTag()) && core.getMapByName(name).isEmpty(),
                "empty creation mode cannot write a draft or create a map");
        new MapCreatorToolActionC2SPacket(MapCreatorToolActionC2SPacket.Action.SAVE_DRAFT, "", "empty-mode-draft",
                BlockPos.ZERO, null).process(player);
        helper.assertTrue(MapCreatorTool.getSelectedType(stack).isEmpty()
                && MapCreatorTool.getDraftMapName(stack).equals("empty-mode-draft"), "an unselected draft can be saved");
        new MapCreatorToolActionC2SPacket(MapCreatorToolActionC2SPacket.Action.SAVE_DRAFT, "cdptdm", "alias-draft",
                BlockPos.ZERO, new BlockPos(3, 3, 3)).process(player);
        helper.assertTrue(MapCreatorTool.getSelectedType(stack).equals("frontline"), "saved aliases are canonicalized");
        var denied = player(helper, false, new ArrayList<>());
        denied.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var beforeDenied = stack.getTag().copy();
        new MapCreatorToolActionC2SPacket(MapCreatorToolActionC2SPacket.Action.CREATE, "frontline", name,
                BlockPos.ZERO, new BlockPos(3, 3, 3)).process(denied);
        helper.assertTrue(beforeDenied.equals(stack.getTag()) && core.getMapByName(name).isEmpty(),
                "non-administrators cannot create maps");
        var folder = ServerMapStorage.get(player.server).paths().map("builtin/frontline", name);
        helper.assertTrue(!Files.exists(folder), "rejected requests create no built-in map directory");
        try {
            new MapCreatorToolActionC2SPacket(MapCreatorToolActionC2SPacket.Action.CREATE, "cdptdm", name,
                    BlockPos.ZERO, new BlockPos(3, 3, 3)).process(player);
            helper.assertTrue(core.getMapByTypeWithName("frontline", name).isEmpty() && !Files.exists(folder),
                    "a retired create request must never bypass deployment");
            var result = MapCreationService.instance().createMap(player, "cdptdm", name, BlockPos.ZERO, new BlockPos(3, 3, 3));
            helper.assertTrue(result.success(), "direct server creation remains supported");
            helper.assertTrue(core.getMapByTypeWithName("frontline", name).isPresent() && Files.isDirectory(folder),
                    "an authorized legacy alias can still create and persist a built-in map");
            helper.assertTrue(MapManagementService.list(player.server).stream().anyMatch(row -> row.roomId().mapName().equals(name)),
                    "the independent management catalog still discovers created maps");
            var team = core.getMapByTypeWithName("frontline", name).orElseThrow().getMapTeams().getTeams().get(0);
            var point = new SpawnPointData(helper.getLevel().dimension(), new BlockPos(1, 1, 1), 0, 0);
            team.addSpawnPointData(point);
            team.addSpawnPointData(new SpawnPointData(helper.getLevel().dimension(), new BlockPos(2, 1, 1), 0, 0));
            team.addSpawnPointData(point.withKind(SpawnPointKind.DYNAMIC_CANDIDATE));
            var tool = new ItemStack(FPSMItemRegister.SPAWN_POINT_TOOL.get());
            player.setItemInHand(InteractionHand.MAIN_HAND, tool);
            denied.setItemInHand(InteractionHand.MAIN_HAND, tool.copy());
            var delete = new SpawnPointToolActionC2SPacket(SpawnPointToolActionC2SPacket.Action.DELETE_SELECTED,
                    "cdptdm", name, team.name, "INITIAL", 1);
            delete.process(denied);
            helper.assertTrue(team.getSpawnPointsData().size() == 2, "point editing requires administration access");
            delete.process(player);
            helper.assertTrue(team.getSpawnPointsData().size() == 2, "retired delete must not use a stale index");
            new SpawnPointToolActionC2SPacket(SpawnPointToolActionC2SPacket.Action.CLEAR_TEAM,
                    "frontline", name, team.name, "INITIAL", 0).process(player);
            helper.assertTrue(team.getSpawnPointsData().size() == 2
                            && team.getSpawnPointsData(SpawnPointKind.DYNAMIC_CANDIDATE).size() == 1,
                    "retired clear cannot mutate either layer");
        } finally {
            core.getMapByTypeWithName("frontline", name).ifPresent(map -> {
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            });
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "map_tools", timeoutTicks = 100)
    public static void mapToolsConsumeBothHandsWithoutDuplicateOpenPackets(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        var hit = new BlockHitResult(pos.getCenter(), Direction.UP, pos, false);
        for (var item : List.of(FPSMItemRegister.MAP_MANAGEMENT_TOOL.get(), FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get())) {
            var owner = player(helper, true, new ArrayList<>());
            owner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(item));
            helper.assertTrue(MapToolItem.priorityHand(owner) == InteractionHand.OFF_HAND,
                    "empty main hand must defer to the offhand tool before using a block");
            owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Blocks.STONE));
            helper.assertTrue(MapToolItem.priorityHand(owner) == null, "ordinary main-hand item keeps vanilla priority");
            owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(FPSMItemRegister.MAP_CREATOR_TOOL.get()));
            helper.assertTrue(MapToolItem.priorityHand(owner) == null, "legacy main-hand input keeps its own routing");
            owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item == FPSMItemRegister.MAP_MANAGEMENT_TOOL.get()
                    ? FPSMItemRegister.MAP_DEPLOYMENT_TOOL.get() : FPSMItemRegister.MAP_MANAGEMENT_TOOL.get()));
            helper.assertTrue(MapToolItem.priorityHand(owner) == InteractionHand.MAIN_HAND,
                    "two tools must resolve to the main hand only");
            for (var hand : InteractionHand.values()) for (boolean admin : List.of(true, false)) {
                var sent = new ArrayList<Packet<?>>();
                var player = player(helper, admin, sent);
                var stack = new ItemStack(item);
                helper.assertTrue(stack.getMaxStackSize() == 1, "map tools are not stackable");
                player.setItemInHand(hand, stack);
                var air = player.gameMode.useItem(player, level, stack, hand);
                level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                var chest = player.gameMode.useItemOn(player, level, stack, hand, hit);
                helper.assertTrue(air.consumesAction() && chest.consumesAction() && player.containerMenu == player.inventoryMenu,
                        "consume air and chest in " + hand + " without sending the old uncorrelated open packet");
                var door = Blocks.OAK_DOOR.defaultBlockState();
                level.setBlock(pos, door, 2);
                level.setBlock(pos.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
                var used = player.gameMode.useItemOn(player, level, stack, hand, hit);
                helper.assertTrue(used.consumesAction() && !level.getBlockState(pos).getValue(DoorBlock.OPEN)
                                && customPayloadCount(sent) == 0,
                        "door must stay closed, only the correlated authorization request may open a tool");
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "map_tools", timeoutTicks = 100)
    public static void heldPreviewBoundsTrafficAndClears(GameTestHelper helper) {
        var sent = new ArrayList<Packet<?>>();
        var admin = player(helper, true, sent);
        var name = "preview-" + UUID.randomUUID().toString().substring(0, 6);
        var created = MapCreationService.instance().createMap(admin, "frontline", name, BlockPos.ZERO, new BlockPos(128, 8, 128));
        helper.assertTrue(created.success(), "preview fixture");
        var map = created.map();
        try {
            var team = map.getMapTeams().getTeams().get(0);
            for (int i = 0; i < 8192; i++)
                team.addSpawnPointData(new SpawnPointData(admin.level().dimension(), new BlockPos(i % 100, 2, i / 100), 0, 0));
            var tool = FPSMItemRegister.SPAWN_POINT_TOOL.get();
            var stack = new ItemStack(tool);
            SpawnPointTool.setSelectedType(stack, "frontline");
            SpawnPointTool.setSelectedMap(stack, name);
            SpawnPointTool.setSelectedKind(stack, "INITIAL");
            admin.setItemInHand(InteractionHand.MAIN_HAND, stack);
            sent.clear();
            tool.syncHeldPreview(admin, stack);
            long initial = customPayloadCount(sent);
            helper.assertTrue(initial > 1 && initial <= 17, "bounded first preview: " + initial);
            for (int i = 0; i < 200; i++) {
                admin.tickCount++;
                tool.syncHeldPreview(admin, stack);
            }
            helper.assertTrue(customPayloadCount(sent) == initial && !admin.getPersistentData().contains("HeldSpawnPointPreviewState"),
                    "idle held tool sends no duplicate points or persistent signature");
            team.removeSpawnPointData(0);
            admin.tickCount += 10;
            tool.syncHeldPreview(admin, stack);
            long changed = customPayloadCount(sent);
            helper.assertTrue(changed > initial && changed <= initial + 18, "bounded update after a visible change");
            SpawnPointTool.clearHeldPreview(admin);
            SpawnPointTool.clearHeldPreview(admin);
            helper.assertTrue(customPayloadCount(sent) == changed + 1, "one cleanup per preview");
        } finally {
            SpawnPointTool.clearHeldPreview(admin);
            FPSMCore.getInstance().unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
        helper.succeed();
    }

    private static long customPayloadCount(List<Packet<?>> sent) {
        return sent.stream().filter(packet -> packet instanceof ClientboundCustomPayloadPacket).count();
    }

    static ServerPlayer managementAdmin(GameTestHelper helper) {
        var player = player(helper, true, new ArrayList<>());
        DeploymentSessionService.receive(player, new MapToolRequest(MapToolRequest.Action.OPEN, UUID.randomUUID(),
                1, ToolKind.MANAGEMENT, ToolSource.KEY, null));
        return player;
    }

    static void logout(ServerPlayer player) {
        DeploymentSessionService.logout(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent(player));
    }

    public static ServerPlayer player(GameTestHelper helper, boolean administrator, List<Packet<?>> sent) {
        return player(helper, () -> administrator, sent);
    }

    public static ServerPlayer player(GameTestHelper helper, java.util.function.BooleanSupplier admin, List<Packet<?>> sent) {
        var server = helper.getLevel().getServer();
        var player = new ServerPlayer(server, helper.getLevel(), new GameProfile(UUID.randomUUID(), "map-tool-test")) {
            @Override public boolean hasPermissions(int permission) { return admin.getAsBoolean() && permission <= 2; }
            @Override public net.minecraft.commands.CommandSourceStack createCommandSourceStack() {
                return super.createCommandSourceStack().withPermission(admin.getAsBoolean() ? 2 : 0);
            }
        };
        var connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override public boolean isConnected() { return true; }
            @Override public void send(Packet<?> packet) { sent.add(packet); }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { sent.add(packet); }
        };
        player.connection = new ServerGamePacketListenerImpl(server, connection, player) {
            @Override public void send(Packet<?> packet) { sent.add(packet); }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { sent.add(packet); }
        };
        return player;
    }
}
