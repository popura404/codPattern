package com.cdp.codpattern.app.match.runtime.termination;

import java.util.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;

/** Serializable recovery evidence; basic operations are implemented by the main mod. */
public final class PlayerRecoveryRecord {
    public UUID player;
    public String room;
    public UUID generation;
    public boolean armed;
    public boolean recovered;
    public boolean recoveryPending;
    /** Grace expired during an active match. Older ledgers default to ordinary room recovery. */
    public boolean offlineDeparture;
    public boolean leavingForTransfer;
    public boolean noPhysics;
    public boolean noGravity;
    public boolean invulnerable;
    public Set<String> persistentTags = new LinkedHashSet<>();
    public String restoreGameMode = GameType.ADVENTURE.getName();
    public boolean clearInventory;

    // A player can leave and rejoin the same generation. Give each admission its own receipt.
    private UUID inventoryOperation;
    transient UUID departureClearGeneration;
    private static final String INVENTORY_RECEIPT = "codpattern_inventory_cleanup";

    public Target returnTarget;
    public Target endTarget;
    public Target respawnTarget;
    public boolean respawnForced;
    public Map<String, AttributeUndo> attributes = new LinkedHashMap<>();
    public Map<String, String> customActions = new LinkedHashMap<>();
    public Set<String> completed = new LinkedHashSet<>();
    public Map<String, String> failures = new LinkedHashMap<>();

    private UUID inventoryOperation() {
        // Pre-receipt ledgers have a single outstanding record per player and generation.
        return inventoryOperation == null ? generation : inventoryOperation;
    }

    boolean inventoryCleared(ServerPlayer member) {
        var tags = member.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        return player.equals(member.getUUID()) && tags.hasUUID(INVENTORY_RECEIPT)
                && inventoryOperation().equals(tags.getUUID(INVENTORY_RECEIPT));
    }

    void recordInventoryClear(ServerPlayer member) {
        if (!player.equals(member.getUUID()) || !member.getInventory().isEmpty())
            throw new IllegalStateException("Cannot record an unverified inventory clear");
        // Forge copies this compound across respawn and End player replacements.
        var root = member.getPersistentData();
        var tags = root.getCompound(Player.PERSISTED_NBT_TAG);
        tags.putUUID(INVENTORY_RECEIPT, inventoryOperation());
        root.put(Player.PERSISTED_NBT_TAG, tags);
    }

    void releaseInventoryReceipt(ServerPlayer member) {
        if (inventoryCleared(member)) {
            var root = member.getPersistentData();
            var tags = root.getCompound(Player.PERSISTED_NBT_TAG);
            tags.remove(INVENTORY_RECEIPT);
            if (tags.isEmpty()) root.remove(Player.PERSISTED_NBT_TAG);
        }
    }

    public static PlayerRecoveryRecord capture(ServerPlayer player, String room, UUID generation) {
        PlayerRecoveryRecord record = new PlayerRecoveryRecord();
        record.player = player.getUUID();
        record.inventoryOperation = UUID.randomUUID();
        record.restoreGameMode = player.gameMode.getGameModeForPlayer().getName();
        record.noPhysics = player.noPhysics;
        record.noGravity = player.isNoGravity();
        record.invulnerable = player.isInvulnerable();
        record.room = room;
        record.generation = generation;
        record.returnTarget = Target.capture(player);
        record.respawnForced = player.isRespawnForced();
        if (player.getRespawnPosition() != null) {
            var pos = player.getRespawnPosition();
            record.respawnTarget = new Target(player.getRespawnDimension().location().toString(),
                    pos.getX(), pos.getY(), pos.getZ(), player.getRespawnAngle(), 0);
        }
        return record;
    }

    public record AttributeUndo(String attribute, String name, double amount, int operation) { }

    public record Target(String dimension, double x, double y, double z, float yaw, float pitch) {
        public static Target capture(ServerPlayer player) {
            return new Target(player.serverLevel().dimension().location().toString(), player.getX(),
                    player.getY(), player.getZ(), player.getYRot(), player.getXRot());
        }
        public static Target of(SpawnPointData point) {
            return point == null ? null : new Target(point.getDimension().location().toString(),
                    point.getX() + .5, point.getY(), point.getZ() + .5, point.getYaw(), point.getPitch());
        }
    }
}
