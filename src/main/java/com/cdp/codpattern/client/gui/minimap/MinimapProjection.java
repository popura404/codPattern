package com.cdp.codpattern.client.gui.minimap;

/** Project world positions about the player with the same rotation and scale as the terrain. */
final class MinimapProjection {
    private final double playerX, playerZ, centerX, centerY, cos, sin;

    MinimapProjection(double playerX, double playerZ, double centerX, double centerY, float rotation,
                      float pixelsPerBlock) {
        this.playerX = playerX;
        this.playerZ = playerZ;
        this.centerX = centerX;
        this.centerY = centerY;
        double radians = Math.toRadians(rotation);
        cos = Math.cos(radians) * pixelsPerBlock;
        sin = Math.sin(radians) * pixelsPerBlock;
    }

    double x(double worldX, double worldZ) {
        return centerX + cos * (worldX - playerX) - sin * (worldZ - playerZ);
    }

    double y(double worldX, double worldZ) {
        return centerY + sin * (worldX - playerX) + cos * (worldZ - playerZ);
    }
}
