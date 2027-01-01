package com.cdp.codpattern.app.match.deployment.api;

import java.util.*;
import net.minecraft.resources.ResourceLocation;

/** Stable local keys, never localized captions. The order of layers and anchor names is significant. */
public record DeploymentDescriptor(String mode, ResourceLocation id, int version, boolean create, boolean resize,
        List<Layer> layers, Set<Access> unifiedAccess) {
    public enum Scope { TEAM, ROLE, SHARED, GLOBAL }
    public enum Shape { POINT, BOX, OBJECT }
    public enum Cardinality { SINGLE, MANY, ORDERED }
    /** Only the displayed and validated volume changes. Both original block coordinates are retained. */
    public enum BoxHeight {
        EXACT, EXTEND_FLAT_UP;

        public int extra(int firstY, int secondY) {
            return this == EXTEND_FLAT_UP && firstY == secondY ? 1 : 0;
        }
    }

    public enum Pick { STANDING, BLOCK, ADJACENT, ABOVE, FEET }
    public enum Action { ADD, MOVE, ROTATE, EDIT, REORDER, DELETE, CLEAR, MERGE, REPAIR }
    public enum Access { READ, CREATE, SAVE, RESIZE }
    public enum Kind { BOOLEAN, INTEGER, DECIMAL, TEXT, ENUM, RESOURCE, REFERENCE, REFERENCES, TABLE }

    /** Blank field compares against the empty string and can express a constant rule. */
    public record Condition(String field, List<String> values, boolean negate) {
        public Condition {
            if (!field.isEmpty()) key(field);
            values = List.copyOf(values);
            if (values.size() > 64 || values.stream().anyMatch(s -> s.length() > 512))
                throw new IllegalArgumentException("Invalid field condition");
        }
        public boolean matches(Map<String,List<String>> fields) {
            var data = fields.getOrDefault(field,List.of());
            return values.contains(data.isEmpty() ? "" : data.get(0)) != negate;
        }
    }

    public record Field(String id, Kind kind, boolean required, String initial, double min, double max,
                        List<String> options, String target, String unit, Condition visibleWhen, Condition writableWhen) {
        public Field(String id, Kind kind, boolean required, String initial, double min, double max,
                     List<String> options, String target) {
            this(id,kind,required,initial,min,max,options,target,"",null,null);
        }
        public boolean visible(Map<String,List<String>> fields) {
            return visibleWhen == null || visibleWhen.matches(fields);
        }
        public boolean writable(Map<String,List<String>> fields) {
            return visible(fields) && (writableWhen == null || writableWhen.matches(fields));
        }
        /** Rows for tables, entries for reference lists. Zero preserves the global limit. */
        public int collectionLimit() { return (int)Math.min(64, max > 0 ? max : 64); }
        public Field {
            key(id);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(initial);
            Objects.requireNonNull(target);
            if (unit.length() > 128) throw new IllegalArgumentException("Invalid unit");
            options = List.copyOf(options);
            if (!Double.isFinite(min) || !Double.isFinite(max) || max < min || options.size() > 256
                    || options.stream().distinct().count() != options.size()
                    || (kind == Kind.ENUM || kind == Kind.RESOURCE || kind == Kind.TABLE) && options.isEmpty()
                    || kind == Kind.TABLE && options.size() > 8
                    || kind == Kind.RESOURCE && options.stream().anyMatch(v -> ResourceLocation.tryParse(v) == null)
                    || (kind == Kind.REFERENCE || kind == Kind.REFERENCES) != !target.isEmpty())
                throw new IllegalArgumentException("Invalid field " + id);
        }
    }

    public record Layer(String section, String id, Scope scope, List<String> keys, Shape shape,
                        Cardinality cardinality, int max, Map<String, Pick> anchors, List<Field> fields,
                        Set<Action> actions, String owner, String component, String heightRepairGroup,
                        BoxHeight boxHeight) {
        public Layer(String section, String id, Scope scope, List<String> keys, Shape shape,
                     Cardinality cardinality, int max, Map<String, Pick> anchors, List<Field> fields,
                     Set<Action> actions, String owner, String component, String heightRepairGroup) {
            this(section, id, scope, keys, shape, cardinality, max, anchors, fields, actions, owner, component,
                    heightRepairGroup, BoxHeight.EXACT);
        }

        public Layer(String section, String id, Scope scope, List<String> keys, Shape shape,
                     Cardinality cardinality, int max, Map<String, Pick> anchors, List<Field> fields,
                     Set<Action> actions, String owner, String component) {
            this(section, id, scope, keys, shape, cardinality, max, anchors, fields, actions, owner, component, "");
        }

        public Layer {
            key(id);
            key(section);
            Objects.requireNonNull(scope);
            Objects.requireNonNull(shape);
            Objects.requireNonNull(cardinality);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(component);
            keys = List.copyOf(keys);
            fields = List.copyOf(fields);
            actions = Set.copyOf(actions);
            anchors = Collections.unmodifiableMap(new LinkedHashMap<>(anchors));
            anchors.forEach((k,v) -> { key(k); Objects.requireNonNull(v); });
            Objects.requireNonNull(boxHeight);
            if (boxHeight != BoxHeight.EXACT && (shape != Shape.BOX || !heightRepairGroup.isEmpty()
                    || anchors.values().stream().anyMatch(p -> p != Pick.BLOCK)))
                throw new IllegalArgumentException("Invalid box height policy " + id);
            if (!heightRepairGroup.isEmpty()) {
                key(heightRepairGroup);
                if (scope != Scope.GLOBAL || cardinality != Cardinality.SINGLE || shape != Shape.BOX
                        || !actions.contains(Action.MOVE)
                        || anchors.values().stream().anyMatch(p -> p != Pick.BLOCK))
                    throw new IllegalArgumentException("Invalid paired height repair " + id);
            }
            if (max < 1 || max > 8192 || cardinality == Cardinality.SINGLE && max != 1
                    || fields.size() > 32 || anchors.isEmpty() || anchors.size() > 32
                    || keys.size() > 128 || keys.stream().anyMatch(k -> k.isBlank() || k.length() > 128)
                    || shape == Shape.POINT && anchors.size() != 1 || shape == Shape.BOX && anchors.size() != 2
                    || scope != Scope.TEAM && keys.isEmpty()
                    || (scope == Scope.SHARED || scope == Scope.GLOBAL) && keys.size() != 1
                    || !component.isEmpty() && ResourceLocation.tryParse(component) == null)
                throw new IllegalArgumentException("Invalid deployment layer " + id);
        }
    }

    public DeploymentDescriptor {
        mode = mode.trim().toLowerCase(Locale.ROOT);
        Objects.requireNonNull(id);
        layers = List.copyOf(layers);
        unifiedAccess = Set.copyOf(unifiedAccess);
        if (version < 1 || mode.isBlank() || layers.isEmpty() || layers.size() > 64)
            throw new IllegalArgumentException("Invalid deployment descriptor " + id);
        var pairs = new HashMap<String, Integer>();
        for (var layer : layers) if (!layer.heightRepairGroup().isEmpty())
            pairs.merge(layer.heightRepairGroup(), 1, Integer::sum);
        if (pairs.values().stream().anyMatch(n -> n != 2))
            throw new IllegalArgumentException("Height repair requires two explicitly paired layers");
    }

    public Layer layer(String key) {
        return layers.stream().filter(v -> v.id().equals(key)).findFirst().orElseThrow();
    }

    /** Semantic ordering for ordered inputs. Never hash an unordered set's iteration order. */
    public String fingerprint() {
        var values = new ArrayList<Object>();
        Collections.addAll(values, mode, id.toString(), version, create, resize, unifiedAccess.stream().sorted().toList());
        for (var layer : layers) {
            Collections.addAll(values, layer.section(), layer.id(), layer.scope(), layer.keys(), layer.shape(),
                    layer.cardinality(), layer.max(), layer.anchors(), layer.fields(),
                    layer.actions().stream().sorted().toList(), layer.owner(), layer.component(), layer.heightRepairGroup(),
                    layer.boxHeight());
        }
        return com.google.common.hash.Hashing.sha256().hashString(new com.google.gson.Gson().toJson(values),
                java.nio.charset.StandardCharsets.UTF_8).toString();
    }

    private static void key(String id) {
        if (!id.matches("[A-Za-z0-9_./:-]{1,128}")) throw new IllegalArgumentException("Invalid key " + id);
    }
}
