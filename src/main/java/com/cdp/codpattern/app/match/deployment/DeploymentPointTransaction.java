package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.GameModeRuntimeRegistry;
import com.cdp.codpattern.app.match.editor.ModePointData;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.app.match.port.ModeMapEditPort;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.TeamSpawnProfile;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import com.phasetranscrystal.fpsmatch.core.map.BaseTeam;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.cdp.codpattern.app.match.deployment.DeploymentCommitService.Stage;

/** A live replacement is scoped to an unoccupied room. Player spawn assignments live on members only. */
final class DeploymentPointTransaction {
    private record Settings(int limit, TeamSpawnProfile profile) { }
    private record Replacement(String team, String layer, List<ModePointData> points) { }

    private final BaseMap map;
    private final RoomId room;
    private final ModeMapEditPort editor;
    private final ModeMapMutationProvider provider;
    private final Map<BaseTeam, Settings> backup = new LinkedHashMap<>();
    private final List<Replacement> replacements = new ArrayList<>();
    private final JsonObject original;

    DeploymentPointTransaction(BaseMap map, ModeMapMutationProvider provider, DeploymentChangeSet changes) {
        this.map = map;
        this.provider = provider;
        this.room = changes.room();
        requireIdleInstance();
        var handle = GameModeRuntimeRegistry.find(room.gameType()).flatMap(runtime -> runtime.roomHandle(map))
                .filter(value -> value.roomId().equals(room)).orElseThrow();
        editor = handle.mapEditPort().orElseThrow();
        var roster = handle.teamPort().orElseThrow();
        for (var layer : changes.layers()) {
            String key = layer.kind().serializedName();
            if (!editor.supportsPointLayer(key) || !roster.hasTeam(layer.team()))
                throw new IllegalArgumentException("Missing team or layer");
            var team = map.getMapTeams().getTeamByName(layer.team()).orElseThrow();
            backup.computeIfAbsent(team, value -> new Settings(value.getPlayerLimit(), value.getSpawnProfile()));
            var points = layer.points().stream().map(entry -> {
                var p = entry.point();
                return new ModePointData(key, ResourceKey.create(Registries.DIMENSION, ResourceLocation.tryParse(p.dimension())),
                        p.pos(), p.yaw(), p.pitch());
            }).toList();
            replacements.add(new Replacement(team.name, key, points));
        }
        original = provider.captureDefinition(map);
    }

    JsonObject original() { return original; }

    void apply(DeploymentCommitService.Checkpoint checkpoint) throws IOException {
        requireIdleInstance();
        for (var replacement : replacements) {
            var name = replacement.team();
            var layer = replacement.layer();
            editor.replacePointLayerPoints(name, layer, replacement.points());
            checkpoint.at(Stage.LAYER);
            if (!replacement.points().equals(editor.pointLayerPoints(name, layer)))
                throw new IllegalStateException("Layer readback mismatch for " + name + "/" + layer);
        }
    }

    void verify(JsonObject expected) {
        requireIdleInstance();
        if (!MapDefinitionComparison.compare(expected, provider.captureDefinition(map)).matches())
            throw new IllegalStateException("Deployment changed an unexpected map field");
    }

    void restore() {
        requireIdleInstance();
        backup.forEach((team, saved) -> team.restoreSettings(saved.limit(), saved.profile()));
        verify(original);
    }

    private void requireIdleInstance() {
        var registered = FPSMCore.getInstance().getMapByTypeWithName(room.gameType(), room.mapName()).orElse(null);
        if (registered != map || map.getMapTeams().hasMembers())
            throw new IllegalStateException("Map replaced or occupied");
    }
}
