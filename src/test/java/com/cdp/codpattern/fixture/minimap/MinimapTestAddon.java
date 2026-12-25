package com.cdp.codpattern.fixture.minimap;

import com.cdp.codpattern.app.match.BuiltInGameModes;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.gui.minimap.MinimapClient;
import com.cdp.codpattern.client.gui.minimap.MinimapData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Install only in an isolated test client. Team modes may already own a display request. */
@Mod("minimap_test")
public final class MinimapTestAddon {
    @Mod.EventBusSubscriber(modid = "minimap_test", value = Dist.CLIENT)
    public static final class Client {
        private static final ResourceLocation MODE = id("mode"), EVENT = id("event"), DATA = id("sensors");
        private static final ResourceLocation NPC = id("test_npc");
        private static boolean registered;
        private static MinimapClient.Session session;
        private static MinimapData.Arena arena;
        private static boolean visibleBeforeRequests;
        private static int ticks, draws;

        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            var mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            if (!registered) {
                MinimapClient.registerRenderer(NPC, (g, marker, frame) -> {
                    draws++;
                    g.fill(-3, -3, 4, 4, frame.color());
                    g.fill(-1, -1, 2, 2, 0xFF182126);
                });
                registered = true;
            }
            if (!"PLAYING".equals(ClientMatchState.currentPhase())) {
                if (session != null) {
                    // A delayed request from the match that just ended must have no effect.
                    MinimapClient.show(MODE, session, arena);
                    check(mc, false, "left-match");
                    session = null;
                }
                ticks = 0;
                return;
            }
            var current = MinimapClient.currentSession().orElse(null);
            if (current == null) return;
            if (current != session) {
                session = current;
                ticks = 0;
                int x = mc.player.getBlockX(), z = mc.player.getBlockZ();
                arena = new MinimapData.Arena(x - 22, z - 10, x + 23, z + 11);
            }
            switch (++ticks) {
                case 2 -> {
                    // Older servers send no arena bounds, even for a built-in team mode.
                    visibleBeforeRequests = isVisible(mc);
                    if (!BuiltInGameModes.isTeamMatchRoom(session.room())) check(mc, false, "default-hidden");
                    var marker = new MinimapData.Marker(NPC, mc.player.getX() + 7, mc.player.getZ(), 0,
                            Component.literal("NPC"), new MinimapData.Style(0xFF35E5AA, 1, 8, false, false));
                    MinimapClient.submit(DATA, session, new MinimapData.Layer(false, List.of(marker), null));
                    check(mc, visibleBeforeRequests, "data-only");
                }
                case 6, 33 -> MinimapClient.show(MODE, session, arena);
                case 10 -> capture(mc, true, "open");
                case 12 -> MinimapClient.show(EVENT, session, arena);
                case 18 -> MinimapClient.hide(MODE, session);
                case 22 -> capture(mc, true, "event-only");
                case 25 -> MinimapClient.hide(EVENT, session);
                case 30 -> capture(mc, visibleBeforeRequests, "closed");
                case 45 -> MinimapClient.submit(EVENT, session, new MinimapData.Layer(true, List.of(), null));
                case 51 -> capture(mc, true, "jammed");
                case 55 -> MinimapClient.clearLayer(EVENT, session);
                case 62 -> capture(mc, true, "restored");
                default -> {}
            }
        }

        private static ResourceLocation id(String path) {
            return ResourceLocation.fromNamespaceAndPath("minimap_test", path);
        }

        private static Path evidence() {
            String dir = System.getProperty("overlay.evidence");
            return dir == null ? null : Path.of(dir);
        }

        private static boolean isVisible(Minecraft mc) {
            return MinimapClient.visibleBounds(mc.getWindow().getGuiScaledHeight()).isPresent();
        }

        private static void check(Minecraft mc, boolean expected, String stage) {
            boolean visible = isVisible(mc);
            String result = stage + " visible=" + visible + " customDraws=" + draws;
            if (visible != expected) throw new AssertionError(result);
            Path dir = evidence();
            if (dir != null) {
                try {
                    Files.writeString(dir.resolve("minimap-checks.txt"), result + System.lineSeparator(),
                            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
        }

        private static void capture(Minecraft mc, boolean visible, String stage) {
            check(mc, visible, stage);
            Path dir = evidence();
            if (dir == null) return;
            try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                image.writeToFile(dir.resolve("minimap-" + stage + ".png"));
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }
    }
}
