package com.cdp.codpattern.client.gui.minimap;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;

public final class MinimapRenderingCompatTest {
    public static void main(String[] args) throws IOException {
        heightChanges();
        projection(1f);
        projection(1.25f);
        outsideTexture();
    }

    private static void heightChanges() {
        var height = new MinimapHeight();
        var ground = new MinimapHeight.Slice(65, 63);
        var upper = new MinimapHeight.Slice(68, 66);
        check(height.sample(65, 63, 0).equals(ground), "First slice must appear immediately");
        check(height.sample(66, 64, 50).equals(ground), "Start jump");
        check(height.sample(65, 63, 400).equals(ground), "Landing cancels jump");
        check(height.sample(66, 64, 1200).equals(ground), "New jump starts a new timer");
        check(height.sample(67, 65, 1600).equals(ground), "Pass an intermediate floor");
        check(height.sample(68, 66, 2100).equals(ground), "Start timing the final floor");
        check(height.sample(68, 66, 3099).equals(ground), "999 ms is too early");
        check(height.sample(68, 66, 3100).equals(upper), "Commit at 1000 ms");
        check(height.sample(65, 63, 3120).equals(upper), "Descent also waits");
        height.reset();
        check(height.sample(65, 63, 3121).equals(ground), "Reopen on the current floor");
    }

    private static void projection(float pixelsPerBlock) {
        double playerX = 24_500_000.25, playerZ = -20_000_000.5;
        for (int rotation : new int[] {0, 45, 90, 135, 180, 270}) {
            var projection = new MinimapProjection(playerX, playerZ, 64, 64, rotation, pixelsPerBlock);
            near(projection.x(playerX, playerZ), 64);
            near(projection.y(playerX, playerZ), 64);
            double dx = projection.x(playerX + 3, playerZ + 4) - 64;
            double dy = projection.y(playerX + 3, playerZ + 4) - 64;
            near(Math.hypot(dx, dy), 5 * pixelsPerBlock);
            double dzX = projection.x(playerX, playerZ + 1) - 64;
            double dzY = projection.y(playerX, playerZ + 1) - 64;
            double dxX = projection.x(playerX + 1, playerZ) - 64;
            double dxY = projection.y(playerX + 1, playerZ) - 64;
            near(dzX * dxX + dzY * dxY, 0);
            near(dxX * dzY - dxY * dzX, pixelsPerBlock * pixelsPerBlock);
        }
        var eastFacing = new MinimapProjection(playerX, playerZ, 64, 64, -90, pixelsPerBlock);
        near(eastFacing.x(playerX + 1, playerZ), 64);
        near(eastFacing.y(playerX + 1, playerZ), 64 - pixelsPerBlock);
    }

    private static void outsideTexture() throws IOException {
        try (InputStream stream = MinimapRenderingCompatTest.class.getResourceAsStream(
                "/assets/codpattern/textures/gui/minimap/outside.png")) {
            check(stream != null, "Missing outside texture");
            BufferedImage pattern = ImageIO.read(stream);
            check(pattern.getWidth() == 120 && pattern.getHeight() == 120, "Viewport texture size");
            int stripe = pattern.getRGB(0, 0), background = pattern.getRGB(1, 0);
            check(stripe != background && (background >>> 24) == 255, "Opaque patterned mask");
            for (int y = 0; y < pattern.getHeight(); y++) {
                for (int x = 0; x < pattern.getWidth(); x++) {
                    check(pattern.getRGB(x, y) == ((x + y) % 6 == 0 ? stripe : background),
                            "One-pixel diagonals every six GUI pixels");
                }
            }
        }
    }

    private static void near(double actual, double expected) {
        check(Math.abs(actual - expected) < 1e-7, "Expected " + expected + ", got " + actual);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
