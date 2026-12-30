package com.cdp.codpattern.app.match.runtime;

import com.cdp.codpattern.app.match.model.ClientModePresentation;
import com.cdp.codpattern.app.match.runtime.network.ModeNetworkPacketSlotRegistry;
import com.cdp.codpattern.client.runtime.ModeClientActionHandlers;
import net.minecraft.resources.ResourceLocation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class ModeContributionCompatTest {
    private ModeContributionCompatTest() {
    }

    public static void main(String[] args) throws Exception {
        absentNetworkContributionsReserveTheirLegacySlot();
        opaqueClientActionsDoNotTypeAddonPayloadsInTheCommonBridge();
        clientPresentationsCarryTheirCompleteNamespace();
        legacySharedPreviewResolvesToBundledJpeg();
        coreServicesContainNoZombiesImplementationReferences();
        mainEntrypointOnlyInstallsCoreBootstrap();
        System.out.println("PASS mode contributions");
    }

    private static void absentNetworkContributionsReserveTheirLegacySlot() {
        ModeNetworkPacketSlotRegistry registry = new ModeNetworkPacketSlotRegistry();
        AtomicInteger discriminator = new AtomicInteger(51);
        require(!registry.registerOrReserve("missing", discriminator::getAndIncrement),
                "an absent addon packet should reserve instead of registering its slot");
        require(discriminator.get() == 52, "the absent addon slot should consume exactly one discriminator");

        AtomicInteger registrations = new AtomicInteger();
        registry.install("installed", registrations::incrementAndGet);
        require(registry.registerOrReserve("installed", discriminator::getAndIncrement),
                "an installed addon packet should execute its registration callback");
        require(registrations.get() == 1 && discriminator.get() == 52,
                "installed packet registration should own allocation and must not also reserve");
    }

    private static void opaqueClientActionsDoNotTypeAddonPayloadsInTheCommonBridge() {
        AtomicInteger handled = new AtomicInteger();
        ModeClientActionHandlers.register("compat:contribution", payload -> {
            if ("payload".equals(payload)) {
                handled.incrementAndGet();
            }
        });
        require(ModeClientActionHandlers.dispatch("compat:contribution", "payload"),
                "installed opaque client actions should dispatch");
        require(handled.get() == 1, "opaque client action payload should reach the installed handler once");
        require(!ModeClientActionHandlers.dispatch("compat:missing", "payload"),
                "missing optional client actions should remain explicit no-ops");
    }

    private static void clientPresentationsCarryTheirCompleteNamespace() {
        ResourceLocation texture = ResourceLocation.fromNamespaceAndPath("external_mode", "textures/gui/modes/shared_preview.png");
        ClientModePresentation presentation = new ClientModePresentation(
                texture, 16, 9, 0xFFFFFFFF, "mode.external.description", "external");
        require(texture.equals(presentation.previewTexture()),
                "client presentation must preserve an addon-owned texture namespace");
    }

    private static void legacySharedPreviewResolvesToBundledJpeg() {
        // Hardpoint passes the original path to the six-argument String constructor.
        var legacy = new ClientModePresentation("textures/gui/modes/shared_preview.png", 3840, 2160,
                0xFFD2B6FF, "mode.codpattern_hardpoint.description", "");
        require(ClientModePresentation.SHARED_PREVIEW.equals(legacy.previewTexture())
                        && "codpattern:textures/gui/modes/shared_preview.jpg".equals(legacy.previewTexture().toString()),
                "legacy shared preview should reuse the lobby's JPEG");
        require(legacy.textureWidth() == 3840 && legacy.textureHeight() == 2160
                        && ClientModePresentation.class.getResource("/assets/codpattern/textures/gui/modes/shared_preview.jpg") != null,
                "shared preview must remain available to legacy addons at 4K");
    }

    private static void coreServicesContainNoZombiesImplementationReferences() throws Exception {
        List<Path> paths = List.of(
                Path.of("src/main/java/com/cdp/codpattern/adapter/forge/network/FpsmPacketRegistrar.java"),
                Path.of("src/main/java/com/cdp/codpattern/client/network/ClientPacketBridgeInstaller.java"),
                Path.of("src/main/java/com/cdp/codpattern/command/ModeDebugCommand.java"),
                Path.of("src/main/java/com/cdp/codpattern/compat/fpsmatch/event/CodTdmEventHandler.java"),
                Path.of("src/main/java/com/cdp/codpattern/compat/fpsmatch/event/ModeObjectInteractionEventHandler.java"),
                Path.of("src/main/java/com/cdp/codpattern/event/client/ClientModEvents.java"),
                Path.of("src/main/java/com/cdp/codpattern/event/client/TdmVanillaHudSuppressor.java"),
                Path.of("src/main/java/com/cdp/codpattern/config/path/ConfigPath.java"),
                Path.of("src/main/java/com/phasetranscrystal/fpsmatch/common/FPSMEvents.java"),
                Path.of("src/main/java/com/cdp/codpattern/client/gui/map/shared/MapToolsClient.java"),
                Path.of("src/main/java/com/phasetranscrystal/fpsmatch/common/item/FPSMItemRegister.java"),
                Path.of("src/main/java/com/phasetranscrystal/fpsmatch/common/item/tool/ToolInteractionClientHandler.java"),
                Path.of("src/main/java/com/phasetranscrystal/fpsmatch/common/packet/OpenMapCreatorToolScreenS2CPacket.java"),
                Path.of("src/main/java/com/phasetranscrystal/fpsmatch/common/packet/OpenSpawnPointToolScreenS2CPacket.java"));
        for (Path path : paths) {
            String source = Files.readString(path);
            require(!source.contains("app.zombies")
                            && !source.contains("client.zombies")
                            && !source.contains("OpenZombies")
                            && !source.contains("ZombiesDeployTool")
                            && !source.contains("ZombiesBoxInteractionBlock")
                            && !source.contains("ZombiesHudOverlay"),
                    "main service depends on a Zombies implementation: " + path);
        }
    }

    private static void mainEntrypointOnlyInstallsCoreBootstrap() throws Exception {
        String mainSource = Files.readString(Path.of("src/main/java/com/cdp/codpattern/CodPattern.java"));
        require(mainSource.contains("CoreBootstrap.install(modEventBus);")
                        && !mainSource.contains("ZombiesBootstrap"),
                "main entrypoint should install only the core bootstrap");
        require(!mainSource.contains("@SubscribeEvent") && !mainSource.contains("ModNetworkChannel.register()"),
                "the main entrypoint must delegate lifecycle wiring to the core bootstrap");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
