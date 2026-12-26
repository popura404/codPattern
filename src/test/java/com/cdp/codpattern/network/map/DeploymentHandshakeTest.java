package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.api.DeploymentAccess.Capability;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import java.util.*;

public final class DeploymentHandshakeTest {
    public static void main(String[] args) {
        var modes = new ArrayList<Capability>();
        for (int i = 0; i < 128; i++)
            modes.add(new Capability("sample_" + i, "c".repeat(64), EnumSet.allOf(Access.class)));
        var encoded = DeploymentHandshake.encode(modes);
        var read = DeploymentHandshake.decode(encoded);
        if (read.size() != 128 || !read.values().containsAll(modes)) throw new AssertionError();
        reject(() -> DeploymentHandshake.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        reject(() -> DeploymentHandshake.decode(Arrays.copyOf(encoded, encoded.length - 1)));
        reject(() -> DeploymentHandshake.decode(DeploymentHandshake.encode(List.of(modes.get(0), modes.get(0)))));
        for (int at : new int[]{0, 1, 3, 7}) {
            byte[] copy = encoded.clone();
            copy[at] ^= 1;
            reject(() -> DeploymentHandshake.decode(copy));
        }
        modes.add(modes.get(0));
        reject(() -> DeploymentHandshake.encode(modes));
        System.out.println("PASS negotiation, 128 entries " + encoded.length + " bytes, 8 invalid inputs rejected");
    }

    private static void reject(Runnable input) {
        try { input.run(); throw new AssertionError("Invalid negotiation accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
