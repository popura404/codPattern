package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentResources.*;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.*;
import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Only registered IDs cross the recovery boundary. Actual paths always come from the current provider. */
record DeploymentResourcesPlan(Map<String,String> paths, Map<String,Optional<String>> before,
                               Map<String,Optional<String>> after, List<DeploymentBlocks.Change> blocks) {
    static final String OWNERS = "@ownership", MANIFEST = "deployment/owned.json";
    private static final Gson JSON = new Gson();
    record Claim(String owner, String material, int x, int y, int z) {
        BlockPos pos() { return new BlockPos(x,y,z); }
    }
    record Manifest(UUID world, RoomId room, String dimension, List<Claim> claims) {}
    record Record(Manifest manifest,String digest) {}

    static DeploymentResourcesPlan empty() {
        return new DeploymentResourcesPlan(Map.of(),Map.of(),Map.of(),List.of());
    }
    static DeploymentResources freeze(DeploymentResources provider) {
        var paths = Map.copyOf(provider.files());
        var blocks = Map.copyOf(provider.blocks());
        if (paths.size() + (blocks.isEmpty()?0:1)>15 || blocks.size()>256)
            throw new IllegalArgumentException("Resource budget");
        var used = new HashSet<>(Set.of(MANIFEST));
        paths.forEach((id,path) -> {
            if (!id.matches("[a-z][a-z0-9_-]{0,63}") || id.equals("definition")
                    || !path.matches("deployment/[a-z][a-z0-9_-]{0,63}\\.(json|txt|dat)")
                    || path.matches("deployment/(con|aux|prn|nul|com[0-9]|lpt[0-9])\\..*") || !used.add(path))
                throw new IllegalArgumentException("Invalid attached file " + id);
        });
        var facings = Map.copyOf(provider.horizontalFacings());
        if (!blocks.keySet().containsAll(facings.keySet())) throw new IllegalArgumentException("Unknown facility");
        blocks.forEach((key,value) -> {
            DeploymentBlocks.image(value, facings.get(key));
            if (!key.matches("[a-z][a-z0-9_-]{0,63}"))
                throw new IllegalArgumentException("Unsupported block " + value);
        });
        var management = Objects.requireNonNull(provider.managementLayout());
        return new DeploymentResources() {
            @Override public Optional<java.util.function.Function<com.google.gson.JsonObject,List<Placement>>> managementLayout() {
                return management;
            }
            @Override public Map<String,String> files() { return paths; }
            @Override public Map<String,ResourceLocation> blocks() { return blocks; }
            @Override public Map<String,String> horizontalFacings() { return facings; }
            @Override public Plan prepare(DeploymentWriter.Base base, DeploymentWriter.Candidate result,
                                          Map<String,Optional<String>> previous) {
                return provider.prepare(base,result,previous);
            }
        };
    }

    static Map<String,String> paths(String mode) {
        var provider = ModeModules.catalog().deploymentProvider(mode).flatMap(DeploymentProvider::resources);
        if (provider.isEmpty()) return Map.of();
        var paths = new TreeMap<>(provider.get().files());
        if (!provider.get().blocks().isEmpty()) paths.put(OWNERS,MANIFEST);
        return Collections.unmodifiableMap(paths);
    }

    static Optional<String> read(Path file) throws IOException {
        StorageFiles.checkPath(file);
        if (Files.notExists(file,NOFOLLOW_LINKS)) return Optional.empty();
        if (!Files.isRegularFile(file,NOFOLLOW_LINKS) || Files.size(file) > 2*1024*1024)
            throw new IOException("Invalid attached file " + file);
        return Optional.of(Files.readString(file));
    }
    static String digest(Manifest m) {
        return com.cdp.codpattern.network.map.DeploymentFrame.digest(
                JSON.toJson(m).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    static Manifest decode(String text, UUID world) throws IOException {
        var r = JSON.fromJson(text,Record.class);
        var m = r.manifest();
        if (!world.equals(m.world()) || m.claims().size()>8192 || !digest(m).equals(r.digest()))
            throw new IOException("Untrusted ownership manifest");
        return m;
    }
    private static Map<BlockPos,Claim> layout(DeploymentResources spec,List<Placement> items,
                                               List<DeploymentData.Element> elements) {
        var ids = new HashMap<String,DeploymentData.Element>();
        elements.forEach(e -> ids.put(e.id(),e));
        var result = new LinkedHashMap<BlockPos,Claim>();
        for (var i : items) {
            var p = i.position();
            var material = spec.blocks().get(i.kind());
            if (material==null || !ids.containsKey(i.owner()) || !ids.get(i.owner()).anchors().containsValue(p)
                    || result.put(p,new Claim(i.owner(),DeploymentBlocks.image(material,
                            spec.horizontalFacings().get(i.kind())),p.getX(),p.getY(),p.getZ())) != null)
                throw new DeploymentBatch.Rejected("invalid_target",i.owner(),"");
        }
        return result;
    }

    static DeploymentResourcesPlan prepare(DeploymentProvider provider, ServerLevel level, DeploymentWriter.Base base,
          DeploymentWriter.Candidate candidate, Path root) throws IOException {
        var optional = provider.resources();
        if (optional.isEmpty()) return empty();
        var spec = optional.get();
        var room = base.room();
        var paths = paths(room.gameType());
        var before = new TreeMap<String,Optional<String>>();
        for (var e : paths.entrySet()) if (!OWNERS.equals(e.getKey())) before.put(e.getKey(),read(root.resolve(e.getValue())));
        var plan = spec.prepare(base,candidate,Map.copyOf(before));
        if (!before.keySet().containsAll(plan.files().keySet())) throw new IOException("Unregistered file");
        var after = new TreeMap<>(before);
        after.putAll(plan.files());
        for (var value : after.values()) if (value.isPresent()
                && value.get().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>2*1024*1024)
            throw new IOException("Attachment too large");
        var old = layout(spec,plan.before(),base.elements());
        var next = layout(spec,plan.after(),candidate.elements());
        var changes = new ArrayList<DeploymentBlocks.Change>();
        if (!spec.blocks().isEmpty() && (!old.isEmpty() || !next.isEmpty() || Files.exists(root.resolve(MANIFEST),NOFOLLOW_LINKS))) {
            UUID world = ToolWorldIdentity.get(level.getServer());
            var source = read(root.resolve(MANIFEST));
            before.put(OWNERS,source);
            var owners = new LinkedHashMap<BlockPos,Claim>();
            if (source.isPresent()) {
                var current = decode(source.get(),world);
                if (!room.equals(current.room()) || !base.dimension().equals(current.dimension()))
                    throw new IOException("Owner identity mismatch");
                for (var c : current.claims())
                    if (!c.equals(old.get(c.pos())) || owners.put(c.pos(),c)!=null)
                        throw new IOException("Ownership disagrees with definition " + c);
            }
            var all = new LinkedHashSet<>(old.keySet());
            all.addAll(next.keySet());
            var affected = new HashSet<BlockPos>();
            for (var p : all) {
                var from = old.get(p);
                var to = next.get(p);
                var owner = to == null ? from.owner() : to.owner();
                boolean repair = candidate.repairs().contains(owner);
                if (Objects.equals(from,to) && !repair) continue;
                if (changes.size()>=256) throw new DeploymentBatch.Rejected("too_large",owner,"");
                if (from != null && !owners.containsKey(p) && !(repair && from.equals(to)))
                    throw new DeploymentBatch.Rejected("unowned",owner,"");
                if (DeploymentTransactionJournal.reserved(level.getServer(),base.dimension(),p))
                    throw new DeploymentBatch.Rejected("recovery_required",owner,"");
                var beforeId = owners.containsKey(p) ? from.material() : DeploymentBlocks.AIR;
                var afterId = to == null ? DeploymentBlocks.AIR : to.material();
                try {
                    changes.add(DeploymentBlocks.prepare(level,p,owner,beforeId,afterId,repair));
                } catch (DeploymentBlocks.Unavailable unavailable) {
                    throw new DeploymentBatch.Rejected("unloaded",owner,"");
                } catch (IOException changed) {
                    throw new DeploymentBatch.Rejected("unowned",owner,"");
                }
                affected.add(p);
                if (to==null) owners.remove(p); else owners.put(p,to);
            }

            after.put(OWNERS,source);
            if (!affected.isEmpty()) {
                checkOtherOwners(ServerMapStorage.get(level.getServer()),root,world,base.dimension(),affected);
                var m = new Manifest(world,room,base.dimension(),List.copyOf(owners.values()));
                after.put(OWNERS,owners.isEmpty()?Optional.empty():Optional.of(JSON.toJson(new Record(m,digest(m)))));
            }
        }
        after.entrySet().removeIf(e -> Objects.equals(e.getValue(),before.get(e.getKey())));
        before.keySet().retainAll(after.keySet());
        return new DeploymentResourcesPlan(paths,Map.copyOf(before),Map.copyOf(after),List.copyOf(changes));
    }

    /** Inspect only registered map-directory shapes. Include absent plugins and ignore archived maps. */
    static void checkOtherOwners(ServerMapStorage storage, Path root, UUID world, String dimension,
                                         Set<BlockPos> affected) throws IOException {
        visitManifests(storage.paths().root(), root, (dir, text) -> {
            var other = decode(text, world);
            if (other.dimension().equals(dimension))
                for (var c : other.claims()) if (affected.contains(c.pos()))
                    throw new IOException("Block owned by " + other.room());
        });
    }

    @FunctionalInterface
    interface ManifestReader {
        void accept(Path directory, String text) throws IOException;
    }

    static void visitManifests(Path maps, Path excluded, ManifestReader reader) throws IOException {
        for (var parent : List.of(maps,maps.resolve("builtin"))) {
            StorageFiles.checkPath(parent);
            if (Files.notExists(parent,NOFOLLOW_LINKS)) continue;
            try (var modes = Files.newDirectoryStream(parent)) {
                for (var mode : modes) {
                    if (!mode.getFileName().toString().matches("[a-z0-9][a-z0-9_-]*")) continue;
                    StorageFiles.checkPath(mode);
                    if (!Files.isDirectory(mode,NOFOLLOW_LINKS)) continue;
                    try (var dirs = Files.newDirectoryStream(mode,"m-*")) {
                        for (var dir : dirs) {
                            if (dir.equals(excluded)) continue;
                            var text = read(dir.resolve(MANIFEST));
                            if (text.isPresent()) reader.accept(dir, text.get());
                        }
                    }
                }
            }
        }
    }
}
