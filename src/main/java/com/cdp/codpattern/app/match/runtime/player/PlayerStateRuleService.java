package com.cdp.codpattern.app.match.runtime.player;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchCoreGateway;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Server-thread policy. Never holds a player object or serializes overrides. */
public final class PlayerStateRuleService {
    private static final Optional<PlayerStateRules> DEFAULTS = Optional.of(PlayerStateRules.defaults());
    private final FPSMCore core;
    private final Map<String, PlayerStateRules> modes = new HashMap<>();
    private final Map<BaseMap, Scope> rooms = new IdentityHashMap<>();

    private static final class Scope {
        UUID generation;
        PlayerStateRules patch = PlayerStateRules.inherit();
        PlayerStateRules effective;
        final Map<UUID, PlayerStateRules> players = new HashMap<>();
        final Map<UUID, PlayerStateRules> resolved = new HashMap<>();

        void refresh(PlayerStateRules mode) {
            effective = mode.overlay(patch);
            resolved.clear();
            players.forEach((id, rules) -> resolved.put(id, effective.overlay(rules)));
        }
    }

    public PlayerStateRuleService(FPSMCore core) { this.core = core; }

    public static PlayerStateRuleService get(MinecraftServer server) {
        var core = FPSMCore.getInstance();
        if (core.getServer() != server || !server.isSameThread())
            throw new IllegalStateException("Player rules require the current server thread");
        return core.playerStateRules();
    }

    private void checkThread() {
        if (get(core.getServer()) != this) throw new IllegalStateException("Expired player state service");
    }

    public static Optional<PlayerStateRules> resolve(ServerPlayer player) {
        if (player == null || !FPSMCore.initialized() || FPSMCore.getInstance().getServer() != player.server)
            return Optional.empty();
        return FPSMCore.getInstance().playerStateRules().effective(player);
    }

    public Optional<PlayerStateRules> effective(ServerPlayer player) {
        checkThread();
        if (player == null || player.server != core.getServer()
                || core.getServer().getPlayerList().getPlayer(player.getUUID()) != player) return Optional.empty();
        var map = core.getMapByPlayerWithSpec(player).orElse(null);
        if (map == null || FpsMatchCoreGateway.roomHandle(map).isEmpty()) return Optional.empty();
        var scope = scope(map, false);
        if (scope != null) return Optional.of(scope.resolved.getOrDefault(player.getUUID(), scope.effective));
        return modes.isEmpty() ? DEFAULTS : Optional.of(modeRules(map));
    }

    private PlayerStateRules modeRules(BaseMap map) {
        return modes.getOrDefault(map.getGameType(), DEFAULTS.orElseThrow());
    }

    public void setMode(String mode, PlayerStateRules rules) {
        checkThread();
        String id = GameModeRegistry.canonicalize(Objects.requireNonNull(mode));
        if (!core.isRegistered(id)) throw new IllegalArgumentException("Unregistered mode: " + id);
        if (PlayerStateRules.inherit().equals(Objects.requireNonNull(rules))) modes.remove(id);
        else modes.put(id, DEFAULTS.orElseThrow().overlay(rules));
        rooms.forEach((map, scope) -> {
            if (map.getGameType().equals(id)) scope.refresh(modeRules(map));
        });
    }

    public void clearMode(String mode) { setMode(mode, PlayerStateRules.inherit()); }

    public void setRoom(BaseMap map, PlayerStateRules rules) {
        requireRoom(map);
        Objects.requireNonNull(rules);
        var scope = scope(map, true);
        scope.patch = rules;
        scope.refresh(modeRules(map));
        prune(map, scope);
    }

    public void clearRoom(BaseMap map) { setRoom(map, PlayerStateRules.inherit()); }

    public void setPlayer(BaseMap map, ServerPlayer player, PlayerStateRules rules) {
        requirePlayer(map, player);
        Objects.requireNonNull(rules);
        var scope = scope(map, true);
        scope.players.put(player.getUUID(), rules);
        scope.resolved.put(player.getUUID(), scope.effective.overlay(rules));
    }

    public void clearPlayer(BaseMap map, ServerPlayer player) {
        requirePlayer(map, player);
        forget(map, player.getUUID());
    }

    private void requireRoom(BaseMap map) {
        checkThread();
        if (!core.isRegistered(map) || FpsMatchCoreGateway.roomHandle(map).isEmpty() || map.recoveryBlocked())
            throw new IllegalArgumentException("Unregistered or unavailable room");
    }

    private void requirePlayer(BaseMap map, ServerPlayer player) {
        requireRoom(map);
        if (player == null || player.server != core.getServer()
                || core.getServer().getPlayerList().getPlayer(player.getUUID()) != player
                || core.getMapByPlayerWithSpec(player).orElse(null) != map || !map.hasRegisteredMember(player))
            throw new IllegalArgumentException("Player is not a current room member");
    }

    private Scope scope(BaseMap map, boolean create) {
        var scope = rooms.get(map);
        if (scope == null && !create) return null;
        var recovery = RoomTerminationService.get(core.getServer());
        var room = RoomTerminationService.id(map);
        UUID current = recovery.terminated(room) ? null : recovery.existingGeneration(room).orElse(null);
        // An empty waiting room may not yet own a recovery record. The first admission binds it.
        if (scope != null && scope.generation != null && !scope.generation.equals(current)) {
            rooms.remove(map);
            scope = null;
        }
        if (scope == null && create) {
            scope = new Scope();
            scope.refresh(modeRules(map));
            rooms.put(map, scope);
        }
        if (scope != null) scope.generation = current;
        return scope;
    }

    private void prune(BaseMap map, Scope scope) {
        if (scope.players.isEmpty() && scope.patch.equals(PlayerStateRules.inherit())) rooms.remove(map);
    }

    /** Called synchronously by the authoritative roster, including team switches and disconnects. */
    public void forget(BaseMap map, UUID id) {
        if (!rooms.containsKey(map)) return;
        checkThread();
        var scope = scope(map, false);
        if (scope == null) return;
        scope.players.remove(id);
        scope.resolved.remove(id);
        prune(map, scope);
    }

    public void retired(BaseMap map) { checkThread(); rooms.remove(map); }

    /** The deployment exchange is generation-neutral. Keep the exact room patch and its generation binding. */
    public void transferIdleScope(BaseMap detached, BaseMap registered) {
        checkThread();
        if (core.isRegistered(detached) || !core.isRegistered(registered)
                || !RoomTerminationService.id(detached).equals(RoomTerminationService.id(registered))
                || detached.getServerLevel() != registered.getServerLevel()
                || !com.cdp.codpattern.config.storage.ServerMapStorage.get(core.getServer())
                .managementReserved(registered.getGameType())
                || detached.getMapTeams().hasMembers() || registered.getMapTeams().hasMembers()
                || rooms.containsKey(registered))
            throw new IllegalStateException("Invalid room rule exchange");
        var scope = rooms.get(detached);
        if (scope == null) return;
        if (!scope.players.isEmpty() || !scope.resolved.isEmpty())
            throw new IllegalStateException("Room still owns player rules");
        rooms.put(registered, scope);
        rooms.remove(detached);
    }

    public Optional<PlayerStateRules> roomPatch(BaseMap map) {
        checkThread();
        return Optional.ofNullable(rooms.get(map)).map(scope -> scope.patch);
    }

    public void close() {
        checkThread();
        modes.clear();
        rooms.clear();
    }
}
