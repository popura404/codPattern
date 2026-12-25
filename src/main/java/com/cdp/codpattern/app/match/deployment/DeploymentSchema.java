package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.editor.PointLayerDefinition;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Static mode capabilities. Runtime permissions and the current room state are checked separately. */
public record DeploymentSchema(String mode, boolean create, boolean resize, List<Layer> layers) {
    public enum Pick { BLOCK, STANDING_SURFACE }
    public enum Parameter { YAW }
    public enum Action { ADD, MOVE, ROTATE, DELETE, CLEAR, MERGE }

    public record Layer(SpawnPointKind kind, PointLayerDefinition definition, Pick pick,
                        Set<Parameter> parameters, Set<Action> actions) {
        public Layer {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(definition);
            Objects.requireNonNull(pick);
            parameters = Set.copyOf(parameters);
            actions = Set.copyOf(actions);
        }

        public String id() { return definition.key(); }
        public String displayNameKey() { return definition.displayNameKey(); }
        public boolean teamScoped() { return definition.teamScoped(); }
    }

    public DeploymentSchema {
        Objects.requireNonNull(mode);
        layers = List.copyOf(layers);
    }

    public static Optional<DeploymentSchema> find(String mode) {
        return ModeModules.catalog().deployment(mode).map(DeploymentContributor::schema);
    }

    public Pick boundaryPick() { return Pick.BLOCK; }
    public boolean dynamic() { return supports(SpawnPointKind.DYNAMIC_CANDIDATE); }

    public boolean supports(SpawnPointKind kind) {
        return layers.stream().anyMatch(layer -> layer.kind() == kind);
    }

    public boolean supports(SpawnPointKind kind, Action action) {
        return layers.stream().anyMatch(layer -> layer.kind() == kind && layer.actions().contains(action));
    }

    /** Uses the in-progress definition. Global catalog lookups are forbidden during freeze. */
    public void validate(GameModeDefinition definition) {
        if (definition.runtimeProvider().isEmpty() || definition.persistenceProvider().isEmpty())
            throw new IllegalStateException("Missing deployment providers for " + mode);
        var editor = definition.editorSchema().orElseThrow(() -> new IllegalStateException("Missing editor for " + mode));
        var seen = EnumSet.noneOf(SpawnPointKind.class);
        for (Layer layer : layers) {
            if (!seen.add(layer.kind()) || !layer.kind().serializedName().equals(layer.id())
                    || editor.pointLayer(layer.id()).filter(layer.definition()::equals).isEmpty()
                    || layer.displayNameKey().isBlank() || !layer.teamScoped() || !layer.definition().repeatable()
                    || layer.pick() != Pick.STANDING_SURFACE || layer.actions().isEmpty())
                throw new IllegalStateException("Invalid deployment layer " + mode + "/" + layer.id());
            if (layer.actions().contains(Action.ROTATE) && !layer.parameters().contains(Parameter.YAW)
                    || layer.actions().contains(Action.MERGE) && layer.kind() != SpawnPointKind.DYNAMIC_CANDIDATE
                    || layer.kind() == SpawnPointKind.DYNAMIC_CANDIDATE
                    && !definition.hasCapability(ModeCapability.DYNAMIC_RESPAWN_POINTS))
                throw new IllegalStateException("Unsupported deployment action for " + mode + "/" + layer.id());
        }
        if (!seen.contains(SpawnPointKind.INITIAL)) throw new IllegalStateException("Missing initial layer for " + mode);
    }
}
