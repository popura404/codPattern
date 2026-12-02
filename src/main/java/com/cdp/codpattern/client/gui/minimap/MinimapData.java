package com.cdp.codpattern.client.gui.minimap;

import com.cdp.codpattern.CodPatternConstants;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.List;
import java.util.Objects;

/** Client-side minimap inputs. Positions and arena bounds use world X/Z, never GUI pixels. */
public final class MinimapData {
    public static final ResourceLocation ALLY = id("ally");
    public static final ResourceLocation ENEMY = id("enemy");
    public static final ResourceLocation NPC = id("npc");
    public static final ResourceLocation OBJECTIVE = id("objective");
    public static final ResourceLocation TRACKED = id("tracked");

    private MinimapData() {}

    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath(CodPatternConstants.MOD_ID, name);
    }

    /** Inclusive minima and exclusive maxima, as for a block-inclusive area's AABB. */
    public record Arena(int minX, int minZ, int maxX, int maxZ) {
        public Arena {
            if (maxX <= minX || maxZ <= minZ) throw new IllegalArgumentException("Empty minimap arena");
        }
    }

    /** World-oriented symbols follow yaw. Scan contacts are visible only within their source's sweep. */
    public record Style(int color, float scale, int order, boolean rotatesWithWorld, boolean scanContact) {
        public Style {
            if (!Float.isFinite(scale) || scale <= 0) throw new IllegalArgumentException("Invalid marker scale");
        }
    }

    public record Marker(ResourceLocation type, double x, double z, float yaw, Component label, Style style) {
        public Marker {
            Objects.requireNonNull(type);
            Objects.requireNonNull(style);
            label = label == null ? Component.empty() : label;
            if (!Double.isFinite(x) || !Double.isFinite(z) || !Float.isFinite(yaw)) {
                throw new IllegalArgumentException("Invalid minimap marker coordinates");
            }
        }
    }

    /** Time on the receiving client level, in ticks. A negative progress means the scan has ended. */
    public record Scan(long receivedTick, int remaining, int scanAge, int interval) {
        public float progress(long gameTick, float partial) {
            long age = Math.max(0, gameTick - receivedTick);
            if (interval <= 0 || age >= remaining) return -1;
            return Mth.clamp((scanAge + age + partial) / interval, 0f, 1f);
        }
    }

    /** One source's complete snapshot. A null scan means no sweep or scan contacts. */
    public record Layer(boolean jammed, List<Marker> markers, Scan scan) {
        public Layer {
            markers = List.copyOf(markers);
        }
    }

    /** GUI coordinates of the marker, its final rotation in degrees and its effective ARGB tint. */
    public record MarkerFrame(double guiX, double guiY, float rotation, float partialTick, int color) {}

    @FunctionalInterface
    public interface MarkerRenderer {
        /** Draw around local (0,0). CDP has already applied projection, rotation, scale and clipping. */
        void draw(GuiGraphics graphics, Marker marker, MarkerFrame frame);

        default boolean visible(Marker marker, MarkerFrame frame) {
            return true;
        }
    }
}
