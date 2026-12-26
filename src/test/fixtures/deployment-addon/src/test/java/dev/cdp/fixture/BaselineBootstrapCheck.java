package dev.cdp.fixture;

/** JVM linkage smoke test using the reobfuscated fixture JAR. Does not replace a Forge handshake. */
public final class BaselineBootstrapCheck {
    public static void main(String[] args) throws Exception {
        Class<?> api = Class.forName("com.cdp.codpattern.app.match.extension.ModeModule");
        try {
            api.getMethod("deploymentProviders");
            throw new AssertionError("baselineJar must be the original V1 distribution");
        } catch (NoSuchMethodException expected) {
            Class.forName("dev.cdp.fixture.DeploymentFixture").getConstructor().newInstance();
            System.out.println("Deployment fixture bootstrap loaded on V1");
        }
    }
}
