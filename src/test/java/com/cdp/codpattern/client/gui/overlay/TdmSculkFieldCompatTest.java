package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.client.gui.overlay.TdmSculkField.Geometry;
import com.cdp.codpattern.client.gui.overlay.TdmSculkField.Outcome;
import com.cdp.codpattern.client.gui.overlay.TdmSculkField.Tile;

public final class TdmSculkFieldCompatTest {
    private TdmSculkFieldCompatTest() {}

    public static void main(String[] args) {
        for (Outcome outcome : Outcome.values()) {
            checkAddOnMask(outcome);
            checkGrowth(new Geometry(960, 540, 400, 225, 332, 192, 295, 134, outcome, true));
            checkGrowth(new Geometry(320, 240, 304, 228, 96, 84, 128, 58, outcome, true));
        }
        System.out.println("PASS TDM settlement sculk compatibility");
    }

    private static void checkAddOnMask(Outcome outcome) {
        // Fingerprints of the original add-on texture, including its growth and packed ABGR colors.
        long expected = switch (outcome) {
            case VICTORY -> -1762466857970279788L;
            case DEFEAT -> 4451770819137505961L;
            case DRAW -> 6417572044232264213L;
        };
        long hash = 1;
        double[] samples = {.08, .25, .5, .75, 1};
        for (Tile tile : TdmSculkField.build(new Geometry(960, 540, 290, 163, 332, 185, 295, 134, outcome, false))) {
            hash = 31 * hash + tile.x;
            hash = 31 * hash + tile.y;
            for (double t : samples) hash = 31 * hash + tile.rgba(tile.alphaAt(t));
        }
        if (hash != expected) throw new AssertionError("Changed add-on mask for " + outcome);
    }

    private static void checkGrowth(Geometry geometry) {
        Tile[] tiles = TdmSculkField.build(geometry);
        Tile[] rebuilt = TdmSculkField.build(geometry);
        if (tiles.length != rebuilt.length) throw new AssertionError("Unstable mask size");
        int early = 0, middle = 0, end = 0, highlights = 0;
        for (int i = 0; i < tiles.length; i++) {
            Tile tile = tiles[i], other = rebuilt[i];
            int a = tile.alphaAt(.08), b = tile.alphaAt(.45), c = tile.alphaAt(1);
            if (tile.x != other.x || tile.y != other.y || tile.rgba(b) != other.rgba(other.alphaAt(.45))) {
                throw new AssertionError("Rebuilding the reduced-motion frame changed a tile");
            }
            if (a > b || b > c || c > 54) throw new AssertionError("Unexpected growth or contrast");
            if (Math.abs(tile.x - geometry.columns() / 2) < geometry.columns() * .1
                    && Math.abs(tile.y - geometry.rows() / 2) < geometry.rows() * .1 && c > 0) {
                throw new AssertionError("Bright tile behind the score");
            }
            if (c > 34) highlights++;
            early += a;
            middle += b;
            end += c;
        }
        if (early == 0 || early >= middle || middle >= end || highlights == 0 || highlights > tiles.length * .01) {
            throw new AssertionError("Expected gradual growth with sparse highlights for " + geometry);
        }
    }
}
