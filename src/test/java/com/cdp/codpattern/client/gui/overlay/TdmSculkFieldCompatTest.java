package com.cdp.codpattern.client.gui.overlay;

public final class TdmSculkFieldCompatTest {
    private TdmSculkFieldCompatTest() {}

    public static void main(String[] args) {
        for (var outcome : TdmSculkField.Outcome.values()) {
            var original = field(outcome, false);
            var softened = field(outcome, true);
            if (original.length == 0 || original.length != softened.length) {
                throw new AssertionError("Sculk coverage changed for " + outcome);
            }
            for (double progress : new double[]{.25, .5, 1}) {
                int before = 0, after = 0;
                for (int i = 0; i < original.length; i++) {
                    var a = original[i];
                    var b = softened[i];
                    if (a.x != b.x || a.y != b.y || a.rgba(255) != b.rgba(255)) {
                        throw new AssertionError("Sculk placement or palette changed for " + outcome);
                    }
                    before += a.alphaAt(progress);
                    after += b.alphaAt(progress);
                }
                if (after <= before * .77 || after >= before * .91) {
                    throw new AssertionError("Unexpected sculk opacity for " + outcome + " at " + progress);
                }
            }
        }
        System.out.println("PASS TDM settlement sculk compatibility");
    }

    private static TdmSculkField.Tile[] field(TdmSculkField.Outcome outcome, boolean soften) {
        return TdmSculkField.build(new TdmSculkField.Geometry(960, 540, 290, 163, 332, 185, 295, 134, outcome, soften));
    }
}
