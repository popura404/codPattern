package com.cdp.codpattern.client.state;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Read-only lookups shared by the HUD and combat markers for one roster update. */
public final class ClientRosterIndex {
    public static final ClientRosterIndex EMPTY = new ClientRosterIndex(Map.of());
    private final Map<UUID, String> teams;
    private final Map<String, String> names = new HashMap<>();
    private final Map<UUID, String> firstTeams = new HashMap<>();
    private final Set<UUID> living = new HashSet<>();
    private final Set<UUID> invincible = new HashSet<>();

    static ClientRosterIndex of(Map<String, List<PlayerInfo>> roster) {
        return roster.isEmpty() ? EMPTY : new ClientRosterIndex(roster);
    }

    private ClientRosterIndex(Map<String, List<PlayerInfo>> roster) {
        Map<UUID, String> byId = new HashMap<>();
        roster.forEach((key, players) -> {
            String team = key == null ? "" : key;
            for (PlayerInfo player : players) {
                if (player == null) continue;
                names.putIfAbsent(player.name(), team);
                UUID id = player.uuid();
                if (id == null) continue;
                // Legacy HUD scans take the first match, combat markers take the last.
                String previous = byId.put(id, team);
                if (previous != null) firstTeams.putIfAbsent(id, previous);
                if (player.isAlive()) living.add(id);
                if (player.isInvincible()) invincible.add(id);
            }
        });
        teams = Map.copyOf(byId);
    }

    public boolean isEmpty() { return this == EMPTY; }
    public Map<UUID, String> teamByPlayer() { return teams; }
    public boolean isLiving(UUID id) { return living.contains(id); }
    public boolean isInvincible(UUID id) { return invincible.contains(id); }

    public String firstTeamOf(UUID id) {
        return id == null ? "" : firstTeams.getOrDefault(id, teams.getOrDefault(id, ""));
    }

    public String teamOfName(String name) {
        return name == null || name.isBlank() ? "" : names.getOrDefault(name, "");
    }
}
