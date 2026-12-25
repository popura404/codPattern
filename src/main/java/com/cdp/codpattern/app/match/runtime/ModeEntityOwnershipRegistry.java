package com.cdp.codpattern.app.match.runtime;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** Server-thread runtime view. Only the termination ledger owns durable recovery evidence. */
public final class ModeEntityOwnershipRegistry {
    private static final String ROOM_KEY_TAG = "codpattern_room_key";
    private static final Map<MinecraftServer, ModeEntityOwnershipRegistry> INSTANCES = new IdentityHashMap<>();
    private static final ModeEntityOwnershipRegistry INACTIVE = new ModeEntityOwnershipRegistry(null);

    private MinecraftServer server;
    private final Map<UUID, Entry> entriesByEntityId = new HashMap<>();
    private final Map<ResourceKey<Level>, Set<Entry>> dimensions = new HashMap<>();
    private final Map<RoomId, Set<Entry>> rooms = new HashMap<>();
    private final Map<UUID, WeakReference<Entity>> loaded = new HashMap<>();

    private ModeEntityOwnershipRegistry(MinecraftServer server) {
        this.server = server;
    }

    public static ModeEntityOwnershipRegistry instance() {
        return forServer(ServerLifecycleHooks.getCurrentServer());
    }

    public static synchronized ModeEntityOwnershipRegistry forServer(MinecraftServer server) {
        return server == null ? INACTIVE : INSTANCES.computeIfAbsent(server, ModeEntityOwnershipRegistry::new);
    }

    public static synchronized void close(MinecraftServer server) {
        var registry = INSTANCES.remove(server);
        if (registry == null) return;
        registry.entriesByEntityId.clear();
        registry.dimensions.clear();
        registry.rooms.clear();
        registry.loaded.clear();
        registry.server = null;
    }

    public void register(RoomId roomId, Entity entity) {
        if (roomId == null || entity == null) return;
        if (server == null || entity.getServer() != server || !server.isSameThread() || entity.isRemoved())
            throw new IllegalStateException("Entity registration requires the owning server thread");
        RoomTerminationService.get(server).registerEntity(roomId, entity);
        entity.getPersistentData().putString(ROOM_KEY_TAG, roomId.encode());
        track(new Entry(roomId, entity.level().dimension(), entity.getUUID()), entity);
    }

    private static RoomId key(RoomId room) {
        return RoomId.of(GameModeRegistry.canonicalize(room.gameType()), room.mapName());
    }

    private void track(Entry entry, Entity entity) {
        Entry old = entriesByEntityId.get(entry.entityId());
        if (old != null) detach(old);
        entriesByEntityId.put(entry.entityId(), entry);
        dimensions.computeIfAbsent(entry.dimension(), ignored -> new LinkedHashSet<>()).add(entry);
        rooms.computeIfAbsent(key(entry.roomId()), ignored -> new LinkedHashSet<>()).add(entry);
        loaded.put(entry.entityId(), new WeakReference<>(entity));
    }

    private static <K> void remove(Map<K, Set<Entry>> index, K key, Entry entry) {
        Set<Entry> bucket = index.get(key);
        if (bucket == null) return;
        bucket.remove(entry);
        if (bucket.isEmpty()) index.remove(key);
    }

    /** Forget one observation, never a replacement registered by a lifecycle callback. */
    public boolean detach(Entry entry) {
        if (entry == null || entriesByEntityId.get(entry.entityId()) != entry) return false;
        entriesByEntityId.remove(entry.entityId());
        remove(dimensions, entry.dimension(), entry);
        remove(rooms, key(entry.roomId()), entry);
        loaded.remove(entry.entityId());
        return true;
    }

    /** An old dimension's leave can arrive after the destination joined with the same UUID. */
    public Optional<Entry> detach(Entity entity) {
        if (entity == null) return Optional.empty();
        var ref = loaded.get(entity.getUUID());
        if (ref == null || ref.get() != entity) return Optional.empty();
        var entry = entriesByEntityId.get(entity.getUUID());
        return detach(entry) ? Optional.of(entry) : Optional.empty();
    }

    public Optional<Entry> unregister(Entity entity) {
        if (entity == null || server == null || entity.getServer() != server) return Optional.empty();
        entity.getPersistentData().remove(ROOM_KEY_TAG);
        return detach(entity);
    }

    public Optional<Entry> unregister(UUID entityId) {
        var entry = entriesByEntityId.get(entityId);
        if (entry == null) return Optional.empty();
        // Clear the actual tag while the instance exists, never retain a UUID tombstone.
        Entity entity = loaded.get(entityId).get();
        if (entity != null) entity.getPersistentData().remove(ROOM_KEY_TAG);
        detach(entry);
        return Optional.of(entry);
    }

    public Optional<RoomId> roomIdOf(Entity entity) {
        return entryOf(entity).map(Entry::roomId);
    }

    public Optional<Entry> entryOf(Entity entity) {
        if (entity == null || server == null || entity.getServer() != server || entity.isRemoved())
            return Optional.empty();
        Entry entry = entriesByEntityId.get(entity.getUUID());
        if (entry != null && loaded.get(entity.getUUID()).get() == entity
                && entry.dimension().equals(entity.level().dimension())) {
            return RoomTerminationService.get(server).entityMustBeReclaimed(entity)
                    ? Optional.empty() : Optional.of(entry);
        }
        String roomKey = entity.getPersistentData().getString(ROOM_KEY_TAG);
        if (roomKey.isBlank() || RoomTerminationService.get(server).entityMustBeReclaimed(entity))
            return Optional.empty();
        RoomId room;
        try {
            room = RoomId.decode(roomKey);
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
        Entry restored = new Entry(room, entity.level().dimension(), entity.getUUID());
        track(restored, entity);
        return Optional.of(restored);
    }

    public Optional<Entry> entryOf(UUID entityId) {
        return Optional.ofNullable(entriesByEntityId.get(entityId));
    }

    /** A spawn cancelled after registration can be discarded without a level-leave event. */
    public void checkRemoval(Entry entry) {
        if (entriesByEntityId.get(entry.entityId()) != entry) return;
        Entity entity = loaded.get(entry.entityId()).get();
        if (entity == null || !entity.isRemoved()) return;
        try {
            RoomTerminationService.get(server).acknowledgeRemovedEntity(entity);
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Entity {} removal checkpoint pending", entry.entityId(), failure);
        }
    }

    public boolean isEmpty() {
        return entriesByEntityId.isEmpty() && dimensions.isEmpty() && rooms.isEmpty() && loaded.isEmpty();
    }

    public List<Entry> entries() {
        return List.copyOf(entriesByEntityId.values());
    }

    public List<Entry> entitiesInRoom(RoomId roomId) {
        return roomId == null || rooms.isEmpty() ? List.of() : List.copyOf(rooms.getOrDefault(key(roomId), Set.of()));
    }

    public List<Entry> clearRoom(RoomId roomId) {
        List<Entry> removed = entitiesInRoom(roomId);
        for (Entry entry : removed) unregister(entry.entityId());
        return removed;
    }

    public List<Entry> missingEntities(ServerLevel level) {
        if (level == null || level.getServer() != server) return List.of();
        return missingEntities(level.dimension(), id -> level.getEntity(id) == null);
    }

    List<Entry> missingEntities(ResourceKey<Level> dimension, Predicate<UUID> missing) {
        var bucket = dimensions.get(dimension);
        if (bucket == null) return List.of();
        List<Entry> absent = null;
        for (Entry entry : bucket) {
            if (!missing.test(entry.entityId())) continue;
            if (absent == null) absent = new ArrayList<>();
            absent.add(entry);
        }
        return absent == null ? List.of() : List.copyOf(absent);
    }

    public int clearMissingEntities(ServerLevel level) {
        int removed = 0;
        for (Entry entry : missingEntities(level)) {
            checkRemoval(entry);
            if (detach(entry)) removed++;
        }
        return removed;
    }

    public record Entry(RoomId roomId, ResourceKey<Level> dimension, UUID entityId) {}
}
