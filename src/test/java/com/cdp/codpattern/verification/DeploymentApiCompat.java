package com.cdp.codpattern.verification;

import com.cdp.codpattern.app.match.ModeCatalog;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentContributor;
import com.cdp.codpattern.app.match.deployment.DeploymentSchema;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.tdm.TdmModeModule;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;

/** T01 and the catalog/ABI part of T02. Isolated catalog instances never install test modes globally. */
public final class DeploymentApiCompat {
    private static final String FIRST = "frontline";
    private static final String SECOND = "teamdeathmatch";
    private static final DeploymentReader EMPTY = new DeploymentReader() {
        @Override public List<DeploymentData.Element> read(Context context) { return List.of(); }
        @Override public DeploymentSummary summary(Context context) {
            return new DeploymentSummary(List.of(new DeploymentSummary.Count("entry", "attack", 0)), "");
        }
    };
    private static int checks;

    private DeploymentApiCompat() {}

    public static void main(String[] args) {
        var fields = java.util.Arrays.stream(DeploymentDescriptor.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName).toList();
        check(fields.equals(List.of("mode", "id", "version", "create", "resize", "layers", "unifiedAccess"))
                && DeploymentDescriptor.class.getConstructors().length == 1, "single deployment contract");
        var gateway = com.cdp.codpattern.app.match.deployment.DeploymentGateway.class;
        var methods = java.util.Arrays.stream(gateway.getDeclaredMethods())
                .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
                .map(java.lang.reflect.Method::getName).collect(java.util.stream.Collectors.toSet());
        check(methods.equals(Set.of("receive", "mayDeliver", "hasAssets")), "network gateway API " + methods);
        bundled();
        providers();
        contentActions();
        valueIsolation();
        malformed();
        System.out.printf("PASS T01 / T02 deployment discovery (%d checks)%n", checks);
    }

    private static void bundled() {
        check(MainOnlyVerificationBootstrap.install().equals(List.of(FIRST, SECOND)), "bundled modes");
        DeploymentCatalogChecks.verify();
        var catalog = ModeModules.catalog();
        check(catalog.deploymentProviders().keySet().equals(Set.of(FIRST, SECOND)), "only bundled V1 providers");
        for (String alias : List.of("CDPTDM", "cdptacticaltdm")) {
            var v1 = DeploymentSchema.find(alias).orElseThrow();
            var descriptor = catalog.deploymentProvider(alias).orElseThrow().descriptor();
            check(descriptor.mode().equals(v1.mode()), "canonical V1 mode");
            check(descriptor.create() == v1.create() && descriptor.resize() == v1.resize(), "V1 creation flags");
            check(descriptor.layers().size() == v1.layers().size(), "V1 layer count");
            for (int i = 0; i < v1.layers().size(); i++) {
                var old = v1.layers().get(i);
                var layer = descriptor.layers().get(i);
                check(layer.scope() == Scope.TEAM && layer.shape() == Shape.POINT
                        && layer.keys().equals(List.of("kortac", "specgru")), "real team IDs");
                check(layer.anchors().equals(Map.of("pos", Pick.STANDING)), "standing rule");
                check(layer.actions().size() == old.actions().size() && old.actions().stream()
                        .allMatch(action -> layer.actions().contains(Action.valueOf(action.name()))), "V1 actions");
            }
        }
        check(catalog.deploymentProvider("unknown").isEmpty(), "unknown mode leaked");
        check(catalog().deploymentProvider(FIRST).isEmpty(), "empty contributor list");
        var legacy = TdmModeModule.INSTANCE.deploymentContributors().get(0);
        var unusual = new DeploymentContributor("Legacy Tool", legacy.schema(), legacy.adapter());
        var owner = freeze(List.of(unusual), List.of());
        check(owner.deployment(FIRST).orElseThrow() == unusual && owner.deploymentProvider(FIRST).isPresent(),
                "legacy contributor with non-resource ID");
    }

    private static void providers() {
        var source = new ArrayList<>(List.of(layer("entry", "entries")));
        var one = readOnly(FIRST, "first", source);
        source.clear();
        var two = readOnly(SECOND, "second", List.of(layer("entry", "entries")));
        var catalog = catalog(one, two);
        check(catalog.deployment(FIRST).isEmpty(), "V2 should not invent a V1 writer");
        check(catalog.deploymentProvider(" CDPTDM ").orElseThrow().descriptor().layers().size() == 1,
                "immutable read-only role descriptor");
        check(catalog.deploymentProvider(SECOND).orElseThrow().descriptor().id().equals(key("second")),
                "layer names are local to each mode");
        check(one.descriptor().layers().get(0).keys().equals(List.of("attack", "defend")), "role keys");
        check(one.descriptor().unifiedAccess().equals(Set.of(Access.READ)), "read-only unified grant");
        var original = one.descriptor().fingerprint();
        check(original.length() == 64 && original.equals(readOnly(FIRST, "first",
                List.of(layer("entry", "entries"))).descriptor().fingerprint()), "stable fingerprint");
        check(!original.equals(readOnly(FIRST, "first", List.of(layer("entry", "entries2")))
                .descriptor().fingerprint()), "field ownership changes fingerprint");
        check(one.writer().isEmpty() && one.validator().isEmpty(), "optional writer and validator");
        var alias = catalog(readOnly(" CDPTDM ", "alias", List.of(layer("entry", "entries"))));
        check(alias.deploymentProvider(FIRST).orElseThrow().descriptor().mode().equals(FIRST), "alias before freeze");
    }

    private static DeploymentProvider actions(String mode, List<DeploymentAction> actions) {
        var base = readOnly(mode, mode, List.of(layer("entry", "primary,secondary")));
        return new DeploymentProvider() {
            @Override public DeploymentDescriptor descriptor() { return base.descriptor(); }
            @Override public DeploymentReader reader() { return EMPTY; }
            @Override public List<DeploymentAction> contentActions() { return actions; }
        };
    }

    private static void contentActions() {
        var element = new DeploymentAction(key("inspect"), "gui.inspect", DeploymentAction.Scope.ELEMENT,
                Access.READ, "entry", false);
        var map = new DeploymentAction(key("read"), "gui.read", DeploymentAction.Scope.MAP, Access.READ, "", true);
        var input = new ArrayList<>(List.of(element, map));
        var provider = catalog(actions(FIRST, input)).deploymentProvider(FIRST).orElseThrow();
        input.clear();
        check(provider.contentActions().equals(List.of(element, map)), "frozen actions");
        check(!provider.contentPolicy().allows(null, element, null, false), "default policy must deny");
        check(!com.cdp.codpattern.network.map.DeploymentHandshake.fingerprint(provider).equals(
                com.cdp.codpattern.network.map.DeploymentHandshake.fingerprint(actions(FIRST, List.of(map, element)))),
                "negotiation covers action declarations");
        reject("duplicate action", () -> catalog(actions(FIRST, List.of(map, map))));
        reject("duplicate across modes", () -> catalog(actions(FIRST, List.of(map)), actions(SECOND, List.of(map))));
        reject("wrong namespace", () -> catalog(actions(FIRST, List.of(new DeploymentAction(
                ResourceLocation.parse("other:foreign"), "gui.read", DeploymentAction.Scope.GLOBAL, Access.READ, "", false)))));
        reject("unknown action layer", () -> catalog(actions(FIRST, List.of(new DeploymentAction(
                key("missing"), "gui.read", DeploymentAction.Scope.ELEMENT, Access.READ, "absent", false)))));
        reject("write through read-only", () -> catalog(actions(FIRST, List.of(new DeploymentAction(
                key("save"), "gui.write", DeploymentAction.Scope.MAP, Access.SAVE, "", false)))));
        reject("action elevation", () -> catalog(actions(FIRST, List.of(new DeploymentAction(key("create"), "gui.create",
                DeploymentAction.Scope.MAP, Access.CREATE, "", false)))));
        reject("global layer", () -> catalog(actions(FIRST, List.of(new DeploymentAction(key("global"), "gui.global",
                DeploymentAction.Scope.GLOBAL, Access.READ, "entry", false)))));
    }

    private static void valueIsolation() {
        var pos = new BlockPos.MutableBlockPos(2, 65, -8);
        var values = new ArrayList<>(List.of("zone-1", "zone-2"));
        var element = new DeploymentData.Element("e", "entry", "attack", Map.of("pos", pos),
                0, 0, Map.of("targets", values));
        pos.set(1, 2, 3);
        values.clear();
        check(element.anchors().get("pos").equals(new BlockPos(2, 65, -8)), "immutable anchor");
        check(element.fields().get("targets").equals(List.of("zone-1", "zone-2")), "immutable reference list");
    }

    private static void malformed() {
        var layer = layer("entry", "entries");
        var first = readOnly(FIRST, "first", List.of(layer));
        reject("empty layers", () -> catalog(readOnly(FIRST, "empty", List.of())));
        reject("unknown mode", () -> catalog(readOnly("missing", "stray", List.of(layer))));
        reject("provider ID", () -> catalog(first, readOnly(SECOND, "first", List.of(layer))));
        reject("mode owner", () -> catalog(first, readOnly(FIRST, "other", List.of(layer))));
        reject("mode alias", () -> catalog(first, readOnly("cdptdm", "other", List.of(layer))));
        reject("V1 + V2", () -> freeze(TdmModeModule.INSTANCE.deploymentContributors(), List.of(first)));
        reject("V1 ID", () -> freeze(List.of(TdmModeModule.INSTANCE.deploymentContributors().get(0)),
                List.of(provider(new DeploymentDescriptor(SECOND, ResourceLocation.fromNamespaceAndPath("codpattern", FIRST),
                        1, false, false, List.of(layer), Set.of(Access.READ))))));
        reject("duplicate layer", () -> catalog(readOnly(FIRST, "bad", List.of(layer, layer("entry", "copy")))));
        reject("duplicate owner", () -> catalog(readOnly(FIRST, "bad", List.of(layer, layer("other", "entries")))));
        reject("overlapping owners", () -> catalog(readOnly(FIRST, "bad", List.of(layer, layer("other", "entries.key")))));
        reject("compound owner", () -> catalog(readOnly(FIRST, "bad", List.of(layer("a", "red,blue"),
                layer("b", "blue.points")))));
        reject("partial owner", () -> catalog(readOnly(FIRST, "bad", List.of(layer("a", "red,")))));
        var price = new Field("price", Kind.INTEGER, true, "1", 0, 999, List.of(), "");
        reject("duplicate field", () -> catalog(readOnly(FIRST, "bad", List.of(new Layer("spawn", "entry", Scope.ROLE,
                layer.keys(), Shape.POINT, Cardinality.MANY, 32, layer.anchors(), List.of(price, price), Set.of(), "entries", "")))));
        reject("repeated scope", () -> catalog(readOnly(FIRST, "bad", List.of(new Layer("spawn", "entry", Scope.ROLE,
                List.of("attack", "attack"), Shape.POINT, Cardinality.MANY, 32, layer.anchors(), List.of(), Set.of(), "entries", "")))));
        reject("dangling reference", () -> catalog(readOnly(FIRST, "bad", List.of(new Layer("spawn", "entry", Scope.ROLE,
                layer.keys(), Shape.POINT, Cardinality.MANY, 32, layer.anchors(),
                List.of(new Field("target", Kind.REFERENCE, false, "", 0, 1, List.of(), "missing")),
                Set.of(), "entries", "")))));
        reject("save without writer", () -> catalog(provider(new DeploymentDescriptor(FIRST, key("bad"), 1,
                false, false, List.of(layer), Set.of(Access.READ, Access.SAVE)))));
        reject("missing validator", () -> catalog(new DeploymentProvider() {
            @Override public DeploymentDescriptor descriptor() { return first.descriptor(); }
            @Override public DeploymentReader reader() { return EMPTY; }
            @Override public Optional<DeploymentWriter> writer() {
                return Optional.of((base, result) -> { throw new AssertionError("freeze invoked writer"); });
            }
        }));
        for (var invalid : List.of(Set.of(Access.CREATE), Set.of(Access.SAVE),
                Set.of(Access.READ, Access.CREATE), Set.of(Access.READ, Access.RESIZE))) {
            reject("contradictory access " + invalid, () -> catalog(provider(new DeploymentDescriptor(
                    FIRST, key("bad"), 1, false, false, List.of(layer), invalid))));
        }
        reject("invalid shape", () -> catalog(readOnly(FIRST, "bad", List.of(new Layer("spawn", "area", Scope.ROLE,
                layer.keys(), Shape.BOX, Cardinality.ORDERED, 4, layer.anchors(), List.of(), Set.of(), "areas", "")))));
        reject("non-finite field", () -> catalog(readOnly(FIRST, "bad", List.of(new Layer("spawn", "entry", Scope.ROLE,
                layer.keys(), Shape.POINT, Cardinality.MANY, 32, layer.anchors(),
                List.of(new Field("weight", Kind.DECIMAL, false, "1", 0, Double.NaN, List.of(), "")),
                Set.of(), "entries", "")))));
    }

    private static ResourceLocation key(String id) { return ResourceLocation.fromNamespaceAndPath("api_test", id); }

    private static Layer layer(String id, String owner) {
        return new Layer("spawn", id, Scope.ROLE, List.of("attack", "defend"), Shape.POINT, Cardinality.MANY, 32,
                Map.of("pos", Pick.STANDING), List.of(), Set.of(), owner, "");
    }

    private static DeploymentProvider readOnly(String mode, String id, List<Layer> layers) {
        return provider(new DeploymentDescriptor(mode, key(id), 1, false, false, layers, Set.of(Access.READ)));
    }

    private static DeploymentProvider provider(DeploymentDescriptor value) {
        return new DeploymentProvider() {
            @Override public DeploymentDescriptor descriptor() { return value; }
            @Override public DeploymentReader reader() { return EMPTY; }
        };
    }

    private static ModeCatalog catalog(DeploymentProvider... providers) {
        return freeze(List.of(), List.of(providers));
    }

    private static ModeCatalog freeze(List<DeploymentContributor> legacy, List<DeploymentProvider> providers) {
        return ModeCatalog.create(List.of(new ModeModule() {
            @Override public ResourceLocation id() { return key("module"); }
            @Override public List<GameModeDefinition> definitions() { return TdmModeModule.INSTANCE.definitions(); }
            @Override public List<DeploymentContributor> deploymentContributors() { return legacy; }
            @Override public List<DeploymentProvider> deploymentProviders() { return providers; }
        }));
    }

    private static void reject(String label, Supplier<ModeCatalog> invalid) {
        try {
            invalid.get();
            throw new AssertionError("Catalog accepted " + label);
        } catch (IllegalArgumentException | IllegalStateException expected) {
            check(expected.getMessage() != null && !expected.getMessage().isBlank()
                    && (!(expected instanceof IllegalStateException) || expected.getMessage().contains("api_test:module")),
                    label + " requires a diagnostic with module ID at freeze");
            System.out.println("Rejected " + label + " -> " + expected.getMessage());
        }
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }
}
