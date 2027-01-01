package dev.cdp.fixture;

import com.cdp.codpattern.app.match.ModeModules;
import com.mojang.logging.LogUtils;
import dev.cdp.fixture.v2.PracticeModule;
import net.minecraftforge.fml.common.Mod;

/** Forge enforces the minimum host version on both physical sides. */
@Mod(DeploymentFixture.MOD_ID)
public final class DeploymentFixture {
    public static final String MOD_ID = "deployment_fixture";

    public DeploymentFixture() {
        ModeModules.contribute(new PracticeModule());
        LogUtils.getLogger().info("Deployment fixture: practice module contributed");
    }
}
