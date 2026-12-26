package dev.cdp.fixture;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.common.Mod;

/** The only Forge entry point. Compiles against the original 0.11.0b distribution. */
@Mod(DeploymentFixture.MOD_ID)
public final class DeploymentFixture {
    public static final String MOD_ID = "deployment_fixture";

    public DeploymentFixture() {
        try {
            ModeModule.class.getMethod("deploymentProviders");
        } catch (NoSuchMethodException absent) {
            LogUtils.getLogger().info("Deployment fixture: V1 host, optional practice module disabled");
            return;
        }
        // No V2 types in fields, signatures, annotations or static initializers of this class.
        // A broken installation on a V2 host must be visible, not mistaken for a V1 host.
        try {
            Class<?> bridge = Class.forName("dev.cdp.fixture.v2.PracticeModule", true, getClass().getClassLoader());
            ModeModules.contribute(bridge.asSubclass(ModeModule.class).getConstructor().newInstance());
            LogUtils.getLogger().info("Deployment fixture: practice module contributed");
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not load the deployment fixture bridge", failure);
        }
    }
}
