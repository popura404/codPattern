package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import net.minecraft.resources.ResourceLocation;
import java.util.*;
import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;

public final class DeploymentDirectory {
    private DeploymentDirectory() {}
    private record Frozen(DeploymentDescriptor descriptor, DeploymentReader reader, DeploymentPickPolicy picking,
                          Optional<DeploymentWriter> writer, Optional<DeploymentValidator> validator,
                          Optional<DeploymentResources> resources, List<DeploymentAction> contentActions,
                          DeploymentContentPolicy contentPolicy)
            implements DeploymentProvider {}

    public static Map<String, DeploymentProvider> freeze(List<ModeModule> modules,
            Map<String, GameModeDefinition> definitions, Map<String, String> aliases,
            Map<String, DeploymentContributor> legacy) {
        Map<String, DeploymentProvider> result = new LinkedHashMap<>();
        Set<ResourceLocation> ids = new HashSet<>();
        Set<ResourceLocation> actions = new HashSet<>();
        legacy.forEach((mode, v1) -> {
            var bridge = StandardDeployments.bridge(v1, definitions.get(mode));
            if (!ids.add(bridge.descriptor().id())) fail("Duplicate legacy id " + v1.id());
            result.put(mode, bridge);
        });
        for (var module : modules) {
            var providers = module.deploymentProviders();
            if (providers == null) fail("Missing providers in " + module.id());
            for (var source : providers) {
                String label = module.id().toString();
                try {
                    var d = source.descriptor();
                    label += "/" + d.id();
                    String mode = aliases.get(d.mode());
                    if (mode == null) fail("Unknown mode " + d.mode());
                    if (result.containsKey(mode)) fail("Duplicate deployment " + mode);
                    if (!ids.add(d.id())) fail("Duplicate deployment id " + d.id());
                    if (!mode.equals(d.mode())) d = new DeploymentDescriptor(mode, d.id(), d.version(),
                            d.create(), d.resize(), d.layers(), d.unifiedAccess());
                    var frozen = new Frozen(d, Objects.requireNonNull(source.reader(), "reader"),
                            Objects.requireNonNull(source.picking(), "picking"),
                            Objects.requireNonNull(source.writer(), "writer"),
                            Objects.requireNonNull(source.validator(), "validator"),
                            source.resources().map(DeploymentResourcesPlan::freeze),
                            List.copyOf(source.contentActions()), Objects.requireNonNull(source.contentPolicy(), "contentPolicy"));
                    if (frozen.contentActions().size() > 64) fail("Too many content actions " + mode);
                    for (var action : frozen.contentActions()) {
                        if (!actions.add(action.id())) fail("Duplicate content action " + action.id());
                        if (!action.id().getNamespace().equals(d.id().getNamespace())
                                || !d.unifiedAccess().contains(action.access())
                                || action.scope() == DeploymentAction.Scope.ELEMENT
                                && d.layers().stream().noneMatch(l -> l.id().equals(action.layer())))
                            fail("Invalid content action " + action.id());
                    }
                    validate(frozen, definitions.get(mode));
                    result.put(mode, frozen);
                } catch (RuntimeException bad) {
                    throw new IllegalStateException("Deployment " + label + ": " + bad.getMessage(), bad);
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static void validate(Frozen p, GameModeDefinition definition) {
        var d = p.descriptor();
        Set<String> layers = new HashSet<>(), owners = new HashSet<>();
        boolean writable = p.writer().isPresent();
        if (!writable && p.resources().isPresent()) fail("Missing resource writer");
        if (d.layers().stream().anyMatch(l -> l.actions().contains(Action.REPAIR))
                && p.resources().isEmpty()) fail("Repair requires a recovery provider");
        if ((d.create() || writable) && (definition.runtimeProvider().isEmpty()
                || definition.persistenceProvider().filter(ModeMapMutationProvider.class::isInstance).isEmpty()))
            fail("Missing runtime or mutation codec " + d.mode());
        if (writable && p.validator().isEmpty() || !writable && d.resize()) fail("Missing writer or validator");
        checkAccess(d.unifiedAccess(), d, writable);
        for (var layer : d.layers()) {
            if (!layers.add(layer.id())) fail("Duplicate layer " + layer.id());
            if (new HashSet<>(layer.keys()).size() != layer.keys().size()) fail("Duplicate scope " + layer.id());
            if (!layer.heightRepairGroup().isEmpty() && !p.picking().floorBelow(layer))
                fail("Height repair requires a declared supporting floor " + layer.id());
            var actions = layer.actions();
            if (!actions.isEmpty() && !writable) fail("Missing writer for " + layer.id());
            if (actions.contains(Action.REORDER) && layer.cardinality() != Cardinality.ORDERED
                    || actions.contains(Action.EDIT) && layer.fields().isEmpty()
                    || actions.contains(Action.MERGE) && layer.cardinality() == Cardinality.SINGLE)
                fail("Invalid action in " + layer.id());
            if (layer.owner().isEmpty() && !actions.isEmpty()) fail("Missing field ownership " + layer.id());
            if (!layer.owner().isEmpty()) for (String path : layer.owner().split(",", -1)) {
                if (path.isBlank() || !path.equals(path.trim()) || path.startsWith(".") || path.endsWith(".")
                        || path.contains("..") || path.codePoints().anyMatch(Character::isISOControl)
                        || owners.stream().anyMatch(k -> k.startsWith(path + ".") || path.startsWith(k + "."))
                        || !owners.add(path)) fail("Overlapping or empty field ownership " + path);
            }
            var fields = new HashSet<String>();
            for (var f : layer.fields()) if (!fields.add(f.id())) fail("Duplicate field " + f.id());
            for (var f : layer.fields()) {
                for (var condition : new Condition[]{f.visibleWhen(),f.writableWhen()}) {
                    if (condition != null && !condition.field().isEmpty()
                            && (!fields.contains(condition.field()) || condition.field().equals(f.id())))
                        fail("Invalid condition for " + f.id());
                }
            }
        }
        for (var l : d.layers()) for (var f : l.fields())
            if (!f.target().isEmpty() && !layers.contains(f.target())) fail("Unknown target " + f.target());
    }

    private static void checkAccess(Set<Access> access, DeploymentDescriptor d, boolean writable) {
        if (!access.isEmpty() && !access.contains(Access.READ) || access.contains(Access.CREATE) && !d.create()
                || access.contains(Access.SAVE) && (!writable || d.layers().stream().allMatch(l -> l.actions().isEmpty()))
                || access.contains(Access.RESIZE) && (!d.resize() || !access.contains(Access.SAVE)))
            fail("Invalid access " + access);
    }

    private static void fail(String reason) { throw new IllegalStateException(reason); }
}
