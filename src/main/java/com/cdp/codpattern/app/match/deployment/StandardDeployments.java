package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProvider;
import com.cdp.codpattern.app.match.deployment.api.DeploymentReader;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import net.minecraft.resources.ResourceLocation;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;

/** Discovery and read projection only. V1 mutations retain the original identity and transaction path. */
public final class StandardDeployments implements DeploymentProvider, DeploymentReader {
    private final DeploymentContributor contributor;
    private final GameModeDefinition definition;
    private final DeploymentDescriptor descriptor;

    private StandardDeployments(DeploymentContributor contributor, GameModeDefinition definition) {
        this.contributor = contributor;
        this.definition = definition;
        var schema = contributor.schema();
        var teams = definition.teams().stream().map(TeamDescriptor::teamName).toList();
        var layers = schema.layers().stream().map(layer -> {
            String id = layer.id().toLowerCase(Locale.ROOT);
            var actions = layer.actions().stream().map(action -> Action.valueOf(action.name())).collect(Collectors.toSet());
            return new Layer("points", id, Scope.TEAM, teams, Shape.POINT, Cardinality.MANY,
                    DeploymentSnapshot.MAX_POINTS, Map.of("pos", Pick.STANDING), List.of(), actions, "points." + id, "");
        }).toList();
        var access = EnumSet.of(Access.READ, Access.SAVE);
        if (schema.create()) access.add(Access.CREATE);
        if (schema.resize()) access.add(Access.RESIZE);
        // Contributor IDs used to be arbitrary non-blank strings. Keep those callers loadable.
        String legacy = contributor.id().trim();
        var id = ResourceLocation.tryParse(legacy);
        if (id == null || id.getPath().isEmpty() || !id.toString().equals(legacy)) {
            id = ResourceLocation.fromNamespaceAndPath("codpattern", "legacy/" + identity(legacy));
        }
        descriptor = new DeploymentDescriptor(schema.mode(), id, 1, schema.create(), schema.resize(), layers, access, List.of());
    }

    public static DeploymentProvider bridge(DeploymentContributor contributor, GameModeDefinition definition) {
        return new StandardDeployments(contributor, definition);
    }

    @Override public DeploymentDescriptor descriptor() { return descriptor; }
    @Override public DeploymentReader reader() { return this; }

    @Override
    public List<DeploymentData.Element> read(Context context) {
        var content = contributor.adapter().read(handle(context), contributor.schema());
        if (content.teams().size() > DeploymentSnapshot.MAX_TEAMS || content.points().size() > DeploymentSnapshot.MAX_POINTS)
            throw new IllegalStateException("Oversized standard deployment " + context.room());
        var teams = new HashSet<>(content.teams());
        if (teams.size() != content.teams().size()) throw new IllegalStateException("Duplicate roster entry " + context.room());
        var offsets = new HashMap<String, Integer>();
        var elements = new ArrayList<DeploymentData.Element>(content.points().size());
        for (var point : content.points()) {
            String layer = point.kind().serializedName().toLowerCase(Locale.ROOT);
            String source = layer + "/" + point.team();
            if (!point.dimension().equals(context.dimension()) || !teams.contains(point.team())
                    || !contributor.schema().supports(point.kind())
                    || offsets.merge(source, 1, Integer::sum) != point.source() + 1)
                throw new IllegalStateException("Invalid standard deployment source " + context.room());
            String id = identity(context.revision() + "/points/" + source + "/" + point.source());
            elements.add(new DeploymentData.Element(id, layer, point.team(), Map.of("pos", point.pos()),
                    point.yaw(), point.pitch(), Map.of()));
        }
        return List.copyOf(elements);
    }

    @Override
    public DeploymentSummary summary(Context context) {
        var roster = handle(context).teamPort().orElseThrow();
        var teams = context.map().getMapTeams();
        var counts = new ArrayList<DeploymentSummary.Count>();
        for (var entry : roster.teamDescriptors()) {
            String name = entry.teamName();
            if (!roster.hasTeam(name)) continue;
            var team = teams.getTeamByName(name).orElseThrow();
            for (var layer : contributor.schema().layers()) {
                counts.add(new DeploymentSummary.Count(layer.id().toLowerCase(Locale.ROOT), name,
                        team.getSpawnPointCount(layer.kind())));
            }
        }
        return new DeploymentSummary(counts, "");
    }

    private ModeRoomHandle handle(Context context) {
        return definition.runtimeProvider().orElseThrow().roomHandle(context.map())
                .filter(handle -> context.room().equals(handle.roomId()))
                .orElseThrow(() -> new IllegalStateException("Missing standard deployment handle " + context.room()));
    }

    private static String identity(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
