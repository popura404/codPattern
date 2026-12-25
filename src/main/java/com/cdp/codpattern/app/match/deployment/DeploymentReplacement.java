package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.management.MapMutationResources;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.runtime.player.PlayerStateRules;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchCoreGateway;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import com.phasetranscrystal.fpsmatch.core.map.GiveStartKitsMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.PlayerTeam;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Reversible, same-identity replacement. A detached candidate owns no new scoreboard resources. */
final class DeploymentReplacement {
    private final BaseMap previous;
    private final ModeMapMutationProvider provider;
    private final DeploymentPublication publication;
    private final FPSMCore core;
    private final RoomId room;
    private final JsonObject original;
    private final Set<String> owned;
    private final Optional<PlayerStateRules> rules;
    private final int slot;
    private Map<String, PlayerTeam> entries;
    private BaseMap candidate;
    private boolean transferredTeams;
    private boolean transferredRules;

    DeploymentReplacement(BaseMap previous, ModeMapMutationProvider provider, DeploymentPublication publication) {
        this.previous = previous;
        this.provider = provider;
        this.publication = publication;
        core = FPSMCore.getInstance();
        room = RoomId.of(previous.getGameType(), previous.getMapName());
        original = provider.captureDefinition(previous);
        owned = previous.getMapTeams().createdScoreboardTeamNames();
        rules = core.playerStateRules().roomPatch(previous);
        slot = core.registeredMaps().indexOf(previous);
    }

    void prepare() throws IOException {
        requireActive(previous);
        entries = previous.getMapTeams().replacementTeams();
        try (var ignored = MapMutationResources.reuseOnly(entries.keySet())) {
            candidate = provider.createRenamed(previous.getServerLevel(), publication.candidate().deepCopy(), room.mapName());
        } catch (Exception failure) {
            throw new IOException("Cannot reconstruct " + room, failure);
        }
        if (candidate == previous || core.isRegistered(candidate) || previous.getClass() != candidate.getClass()
                || previous.getServerLevel() != candidate.getServerLevel())
            throw new IllegalStateException("Invalid detached replacement");
        if (previous instanceof GiveStartKitsMap<?> from && candidate instanceof GiveStartKitsMap<?> to) {
            var kits = new LinkedHashMap<String, ArrayList<ItemStack>>();
            from.getStartKits().forEach((team, stacks) -> {
                var copy = new ArrayList<ItemStack>(stacks.size());
                stacks.forEach(stack -> copy.add(stack.copy()));
                kits.put(team, copy);
            });
            to.setStartKits(kits);
        }
        requireActive(previous);
        verifyMap(candidate, publication.expectedRuntime());
    }

    void swap() {
        requireActive(previous);
        core.replaceIdleMap(previous, candidate);
    }

    void transfer() {
        requireActive(candidate);
        previous.getMapTeams().transferScoreboardTeamsTo(candidate.getMapTeams());
        transferredTeams = true;
        core.playerStateRules().transferIdleScope(previous, candidate);
        transferredRules = true;
    }

    void verify() {
        requireActive(candidate);
        if (!transferredTeams || !transferredRules || core.isRegistered(previous)
                || !core.playerStateRules().roomPatch(previous).isEmpty())
            throw new IllegalStateException("Incomplete replacement");
        verifyOwnership(candidate);
        verifyMap(candidate, publication.expectedRuntime());
    }

    void restore() {
        if (candidate != null && candidate != previous && core.isRegistered(candidate))
            core.replaceIdleMap(candidate, previous);
        requireActive(previous);
        if (transferredRules) {
            core.playerStateRules().transferIdleScope(candidate, previous);
            transferredRules = false;
        }
        if (transferredTeams) {
            candidate.getMapTeams().transferScoreboardTeamsTo(previous.getMapTeams());
            transferredTeams = false;
        }
        verifyOwnership(previous);
        if (entries != null && !entries.equals(previous.getMapTeams().replacementTeams()))
            throw new IllegalStateException("Scoreboard restoration mismatch");
        requireDefinition(previous, original);
    }

    private void requireActive(BaseMap map) {
        if (map == null || slot < 0 || core.registeredMaps().get(slot) != map || !core.isRegistered(map)
                || core.getMapByTypeWithName(room.gameType(), room.mapName()).orElse(null) != map
                || map.getMapTeams().hasMembers())
            throw new IllegalStateException("Unexpected active room " + room);
    }

    private void verifyOwnership(BaseMap map) {
        if (!owned.equals(map.getMapTeams().createdScoreboardTeamNames())
                || !rules.equals(core.playerStateRules().roomPatch(map)))
            throw new IllegalStateException("Room ownership mismatch");
    }

    private void verifyMap(BaseMap map, JsonObject expected) {
        var handle = FpsMatchCoreGateway.recoveryHandle(map).orElseThrow();
        if (!room.equals(handle.roomId()) || handle.summaryPort().isRunning()
                || !map.mapArea.equals(handle.summaryPort().mapArea())
                || !entries.equals(map.getMapTeams().replacementTeams()))
            throw new IllegalStateException("Unexpected room, area or team binding");
        var center = BlockPos.containing(map.mapArea.getAABB().getCenter());
        var points = map.getMapTeams().getSpectatorTeam().getSpawnPointsData();
        if (points.size() != 1 || !points.get(0).getPosition().equals(center)
                || !points.get(0).getDimension().equals(map.getServerLevel().dimension()))
            throw new IllegalStateException("Spectator center differs from replacement bounds");
        requireDefinition(map, expected);
    }

    private void requireDefinition(BaseMap map, JsonObject expected) {
        var difference = MapDefinitionComparison.compare(expected, provider.captureDefinition(map));
        if (!difference.matches())
            throw new IllegalStateException("Replacement mismatch at " + difference.differences().get(0).path());
    }
}
