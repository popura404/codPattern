package com.cdp.codpattern.client.gui.minimap;

/** A rigid world-to-GUI rotation about the player. All distances are GUI pixels / world blocks. */
final class MinimapProjection {
    private final double playerX, playerZ, centerX, centerY, cos, sin;

    MinimapProjection(double playerX, double playerZ, double centerX, double centerY, float rotation) {
        this.playerX = playerX;
        this.playerZ = playerZ;
        this.centerX = centerX;
        this.centerY = centerY;
        double radians = Math.toRadians(rotation);
        cos = Math.cos(radians);
        sin = Math.sin(radians);
    }

    double x(double worldX, double worldZ) {
        return centerX + cos * (worldX - playerX) - sin * (worldZ - playerZ);
    }

    double y(double worldX, double worldZ) {
        return centerY + sin * (worldX - playerX) + cos * (worldZ - playerZ);
    }
}
