package com.cdp.codpattern.client.input;

import com.cdp.codpattern.CodPatternConstants;
import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.cdp.codpattern.app.match.deployment.ToolSource;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.mojang.blaze3d.platform.InputConstants;
import com.phasetranscrystal.fpsmatch.common.item.tool.MapToolUseBridge;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class MapToolKeyMappings {
    private static final String CATEGORY = "key.categories.codpattern";
    public static final KeyMapping MANAGEMENT = new KeyMapping(
            "key.codpattern.map_management", KeyConflictContext.IN_GAME, InputConstants.UNKNOWN, CATEGORY);
    public static final KeyMapping DEPLOYMENT = new KeyMapping(
            "key.codpattern.map_deployment", KeyConflictContext.IN_GAME, InputConstants.UNKNOWN, CATEGORY);

    private MapToolKeyMappings() { }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(MANAGEMENT);
        event.register(DEPLOYMENT);
        MapToolUseBridge.install(MapToolsClient::request);
    }

    @Mod.EventBusSubscriber(modid = CodPatternConstants.MOD_ID, value = Dist.CLIENT)
    public static final class Input {
        private Input() { }

        @SubscribeEvent
        public static void key(InputEvent.Key event) {
            if (event.getAction() == GLFW.GLFW_PRESS)
                open(InputConstants.getKey(event.getKey(), event.getScanCode()));
        }

        @SubscribeEvent
        public static void mouse(InputEvent.MouseButton.Pre event) {
            if (event.getAction() == GLFW.GLFW_PRESS
                    && open(InputConstants.Type.MOUSE.getOrCreate(event.getButton()))) event.setCanceled(true);
        }

        private static boolean open(InputConstants.Key key) {
            var mc = Minecraft.getInstance();
            if (mc.screen != null || mc.getOverlay() != null || !mc.isWindowActive()
                    || mc.player == null || !mc.player.isAlive() || mc.level == null) return false;
            // A conflicting binding belongs to one tool for this physical press.
            if (MANAGEMENT.isActiveAndMatches(key)) MapToolsClient.request(ToolKind.MANAGEMENT, ToolSource.KEY);
            else if (DEPLOYMENT.isActiveAndMatches(key)) MapToolsClient.request(ToolKind.DEPLOYMENT, ToolSource.KEY);
            else return false;
            return true;
        }
    }

    /** A screen cannot use the IN_GAME conflict context. Match its own binding and modifier explicitly. */
    public static final class CloseKey {
        private final KeyMapping binding;
        private boolean held;

        public CloseKey(ToolKind kind) {
            binding = kind == ToolKind.MANAGEMENT ? MANAGEMENT : DEPLOYMENT;
            var key = binding.getKey();
            if (!binding.isUnbound() && key.getType() == InputConstants.Type.KEYSYM)
                held = InputConstants.isKeyDown(Minecraft.getInstance().getWindow().getWindow(), key.getValue());
        }

        public boolean pressed(int key, int scanCode, boolean editing) {
            if (binding.isUnbound() || !binding.matches(key, scanCode)) return false;
            boolean first = !held;
            held = true;
            return first && !editing && binding.getKeyModifier().isActive(KeyConflictContext.GUI);
        }

        public void released(int key, int scanCode) {
            if (binding.matches(key, scanCode)) held = false;
        }

        public boolean mouse(int button, boolean editing) {
            return !editing && !binding.isUnbound() && binding.matchesMouse(button)
                    && binding.getKeyModifier().isActive(KeyConflictContext.GUI);
        }
    }
}
