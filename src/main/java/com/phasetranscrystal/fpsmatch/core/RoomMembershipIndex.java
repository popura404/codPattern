package com.phasetranscrystal.fpsmatch.core;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.RoomId;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore.RegisteredRoom;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.world.entity.player.Player;

import java.util.*;

/** Server-thread index. Only live registrations and positive roster entries are retained. */
final class RoomMembershipIndex {
    private final Map<RoomId, RegisteredRoom> names = new HashMap<>();
    private final Map<BaseMap, RegisteredRoom> registrations = new IdentityHashMap<>();
    private final Map<UUID, RegisteredRoom> members = new HashMap<>();
    private final Set<UUID> conflicts = new HashSet<>();
    private final Map<BaseMap, Integer> order = new IdentityHashMap<>();
    private List<BaseMap> ordered = List.of();
    private List<BaseMap> custom = List.of();

    void rebuild(Map<String, List<BaseMap>> games) {
        clear();
        var all = new ArrayList<BaseMap>();
        var overrides = new ArrayList<BaseMap>();
        games.forEach((mode, maps) -> {
            for (BaseMap map : maps) {
                var entry = new RegisteredRoom(RoomId.of(mode, map.mapName), map);
                registrations.put(map, entry);
                names.put(entry.id(), entry);
                order.put(map, all.size());
                all.add(map);
                if (customMembership(map)) overrides.add(map);
                for (UUID id : map.getMapTeams().getJoinedPlayersWithSpec()) {
                    if (members.putIfAbsent(id, entry) != null) conflicts.add(id);
                }
            }
        });
        ordered = List.copyOf(all);
        custom = List.copyOf(overrides);
    }

    private static boolean customMembership(BaseMap map) {
        // An extension may expose participants outside MapTeams. Only those rooms need polling.
        try {
            var type = map.getClass();
            return type.getMethod("checkGameHasPlayer", Player.class).getDeclaringClass() != BaseMap.class
                    || type.getMethod("checkGameHasPlayer", UUID.class).getDeclaringClass() != BaseMap.class
                    || type.getMethod("checkSpecHasPlayer", Player.class).getDeclaringClass() != BaseMap.class;
        } catch (ReflectiveOperationException | SecurityException unavailable) {
            return true;
        }
    }

    List<BaseMap> ordered() { return ordered; }
    boolean registered(BaseMap map) { return registrations.containsKey(map); }
    boolean needsViewerScan(BaseMap map) {
        for (int i = 0; i < custom.size(); i++) if (custom.get(i) == map) return true;
        return false;
    }

    BaseMap find(String mode, String name) {
        if (mode == null || name == null || mode.isBlank() || name.isBlank()) return null;
        var entry = names.get(RoomId.of(GameModeRegistry.canonicalize(mode), name));
        return entry == null || !entry.map().mapName.equals(name) ? null : entry.map();
    }

    void changed(BaseMap map, UUID id) {
        var entry = registrations.get(map);
        if (entry == null) return; // detached constructor, rollback or retired instance
        if (conflicts.contains(id)) {
            repair(id);
        } else if (map.hasRegisteredMember(id)) {
            var previous = members.putIfAbsent(id, entry);
            if (previous != null && previous != entry) {
                LogUtils.getLogger().warn("Conflicting rosters for {} in {} and {}", id, previous.id(), entry.id());
                repair(id);
            }
        } else {
            members.remove(id, entry);
        }
    }

    private RegisteredRoom repair(UUID id) {
        members.remove(id);
        conflicts.remove(id);
        for (var map : ordered) {
            if (map.hasRegisteredMember(id) && members.putIfAbsent(id, registrations.get(map)) != null) {
                conflicts.add(id);
                break;
            }
        }
        return members.get(id);
    }

    RegisteredRoom owner(UUID id) {
        var entry = members.get(id);
        if (entry == null || registrations.get(entry.map()) == entry && entry.map().hasRegisteredMember(id)) return entry;
        LogUtils.getLogger().warn("Repairing stale roster entry for {} in {}", id, entry.id());
        return repair(id);
    }

    BaseMap find(UUID id, Player player, boolean spectators) {
        var entry = members.get(id);
        BaseMap candidate = entry == null ? null : entry.map();
        if (candidate != null && (registrations.get(candidate) != entry || !candidate.hasRegisteredMember(id))) {
            var repaired = owner(id);
            candidate = repaired == null ? null : repaired.map();
        }
        if (conflicts.contains(id)) {
            for (var map : ordered) if (matches(map, id, player, spectators)) return map;
            return null;
        }
        if (candidate != null && !matches(candidate, id, player, spectators)) candidate = null;
        for (int i = 0; i < custom.size(); i++) {
            var map = custom.get(i);
            if (candidate != null && order.get(map) >= order.get(candidate)) break;
            if (matches(map, id, player, spectators)) return map;
        }
        return candidate;
    }

    private static boolean matches(BaseMap map, UUID id, Player player, boolean spectators) {
        return player == null ? map.checkGameHasPlayer(id) :
                map.checkGameHasPlayer(player) || spectators && map.checkSpecHasPlayer(player);
    }

    void clear() {
        names.clear();
        registrations.clear();
        members.clear();
        conflicts.clear();
        order.clear();
        ordered = custom = List.of();
    }
}
