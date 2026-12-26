package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.GameModeRuntimeProvider;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProvider;
import com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.model.*;
import com.cdp.codpattern.app.match.persistence.CommonModeMapData;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;
import com.cdp.codpattern.config.storage.MapStorageRegistration;
import com.google.gson.JsonObject;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.save.FPSMDataManager;
import com.phasetranscrystal.fpsmatch.core.data.save.SaveHolder;
import com.phasetranscrystal.fpsmatch.core.event.RegisterFPSMSaveDataEvent;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import dev.cdp.fixture.DeploymentFixture;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.DistExecutor;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/** A real map factory and storage registration. The only Forge entry point is the V1 bootstrap. */
public final class PracticeModule implements ModeModule, GameModeRuntimeProvider, ModeMapMutationProvider {
    static final String MODE = "practice";
    static final String TITLE = "mode.deployment_fixture.practice";

    public PracticeModule() {
        // Never annotate the optional bridge with @EventBusSubscriber: Forge would load it on V1.
        MinecraftForge.EVENT_BUS.addListener(this::registerStorage);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> PracticeTool::install);
    }

    @Override public ResourceLocation id() { return new ResourceLocation(DeploymentFixture.MOD_ID, "module"); }
    @Override public String gameType() { return MODE; }
    @Override public List<DeploymentProvider> deploymentProviders() { return List.of(PracticeDeployment.INSTANCE); }

    @Override public List<GameModeDefinition> definitions() {
        return List.of(new GameModeDefinition(MODE, List.of(), TITLE, TITLE, "", List.of(), ModeFamily.CUSTOM,
                TeamPolicy.NONE, JoinPolicy.MODE_DEFINED, LifecycleKind.MODE_DEFINED, ScoreboardKind.MODE_DEFINED,
                Set.of(ModeCapability.MATCH_END_TELEPORT, ModeCapability.MODE_SPECIFIC_MAP_FEATURES),
                Optional.of(this), Optional.of(this), Optional.of(ModeEndTeleportSupport.schema()), Optional.empty()));
    }

    @Override public BaseMap createMap(ServerLevel level, String name, AreaData area) {
        return new PracticeMap(level, PracticeData.empty(name, level.dimension().location(), area));
    }

    @Override public Optional<ModeRoomHandle> roomHandle(BaseMap map) {
        return map instanceof PracticeMap practice ? Optional.of(practice.roomHandle()) : Optional.empty();
    }

    @Override public Stream<ModeRoomHandle> listRoomHandles() {
        return FpsMatchMapRegistry.listMaps(MODE).stream().flatMap(map -> roomHandle(map).stream());
    }

    private void registerStorage(RegisterFPSMSaveDataEvent event) {
        var holder = new SaveHolder.Builder<>(PracticeData.CODEC).withReadHandler(this::load)
                .withWriteHandler(manager -> FpsMatchMapRegistry.listMaps(MODE).forEach(map ->
                        manager.saveMapInBatch(MODE, map.getMapName(), () -> save(map, manager))))
                .build();
        event.registerMapData(PracticeData.class, new MapStorageRegistration(MODE, DeploymentFixture.MOD_ID,
                "deployment_practice", List.of(), PracticeData.POLICY, null), holder);
    }

    private void load(PracticeData data) {
        if (FpsMatchMapRegistry.findByName(MODE, data.name()).isPresent()) return;
        ServerLevel level = FPSMCore.getInstance().getServer().getLevel(ResourceKey.create(Registries.DIMENSION, data.level()));
        if (level == null) throw new IllegalArgumentException("Missing practice dimension " + data.level());
        var map = new PracticeMap(level, data);
        try {
            FpsMatchMapRegistry.register(MODE, map);
        } catch (RuntimeException failure) {
            retire(map);
            throw failure;
        }
    }

    @Override public BaseMap createMap(ServerLevel level, CommonModeMapData common, Object payload) {
        if (!MODE.equals(common.gameType()) || !level.dimension().location().toString().equals(common.levelName()))
            throw new IllegalArgumentException("Practice room identity mismatch");
        PracticeData data = payload == null
                ? PracticeData.empty(common.mapName(), level.dimension().location(), common.areaData())
                        .withEnd(common.fallbackExitPoint().orElse(null))
                : (PracticeData) payload;
        if (!data.name().equals(common.mapName()) || !data.area().equals(common.areaData()))
            throw new IllegalArgumentException("Practice payload mismatch");
        return new PracticeMap(level, data);
    }

    @Override public PracticeData capturePayload(BaseMap map) { return ((PracticeMap) map).data(); }
    @Override public void applyPayload(BaseMap map, Object payload) { ((PracticeMap) map).replace((PracticeData) payload); }

    @Override public JsonObject captureDefinition(BaseMap map) {
        return MapDefinitionCodec.encode(PracticeData.CODEC, capturePayload(map));
    }

    @Override public BaseMap createRenamed(ServerLevel level, JsonObject definition, String newName) {
        return new PracticeMap(level, new PracticeData(MapDefinitionCodec.withName(definition, newName)));
    }

    @Override public void save(BaseMap map, FPSMDataManager manager) {
        manager.saveData(capturePayload(map), map.getMapName(), true);
    }

    @Override public FPSMDataManager.DeleteStatus delete(String name, FPSMDataManager manager) {
        return manager.deleteData(PracticeData.class, name);
    }

    @Override public void retire(BaseMap map) { map.getMapTeams().retireCreatedScoreboardTeams(); }
}
