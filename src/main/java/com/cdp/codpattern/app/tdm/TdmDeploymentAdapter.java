package com.cdp.codpattern.app.tdm;

import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.deployment.DeploymentAdapter;
import com.cdp.codpattern.app.match.deployment.DeploymentChangeSet;
import com.cdp.codpattern.app.match.deployment.DeploymentContributor;
import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.DeploymentSnapshot;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.compat.fpsmatch.data.CodTdmDeploymentDefinition;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Set;

import static com.cdp.codpattern.app.match.deployment.DeploymentSchema.Action;

/** Both built-in modes share the team and map editor ports. Hidden historical layers stay on the map. */
final class TdmDeploymentAdapter implements DeploymentAdapter {
    static DeploymentContributor contribute(GameModeDefinition mode) {
        var layers = mode.editorSchema().orElseThrow().pointLayers().stream().map(definition -> {
            var kind = SpawnPointKind.valueOf(definition.key());
            var actions = EnumSet.of(Action.ADD, Action.MOVE, Action.ROTATE, Action.DELETE, Action.CLEAR);
            if (kind == SpawnPointKind.DYNAMIC_CANDIDATE) actions.add(Action.MERGE);
            return new DeploymentSchema.Layer(kind, definition, DeploymentSchema.Pick.STANDING_SURFACE,
                    Set.of(DeploymentSchema.Parameter.YAW), actions);
        }).toList();
        return new DeploymentContributor("codpattern:" + mode.gameType(),
                new DeploymentSchema(mode.gameType(), true, true, layers), new TdmDeploymentAdapter());
    }

    @Override
    public Definitions prepare(JsonObject persisted, JsonObject runtime, DeploymentChangeSet changes) {
        return CodTdmDeploymentDefinition.prepare(persisted, runtime, changes);
    }

    @Override
    public Content read(ModeRoomHandle handle, DeploymentSchema schema) {
        var roster = handle.teamPort().orElseThrow();
        var editor = handle.mapEditPort().orElseThrow();
        var teams = new ArrayList<String>();
        var points = new ArrayList<DeploymentSnapshot.Point>();
        for (var descriptor : roster.teamDescriptors()) {
            String team = descriptor.teamName();
            if (!roster.hasTeam(team)) continue;
            teams.add(team);
            for (var layer : schema.layers()) {
                if (!editor.supportsPointLayer(layer.id())) throw new IllegalStateException("Missing layer " + layer.id());
                var entries = editor.pointLayerPoints(team, layer.id());
                for (int index = 0; index < entries.size(); index++) {
                    var entry = entries.get(index);
                    points.add(new DeploymentSnapshot.Point(index, team, layer.kind(), entry.dimension().location().toString(),
                            entry.position(), entry.yaw(), entry.pitch()));
                }
            }
        }
        return new Content(teams, points);
    }
}
