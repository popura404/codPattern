package com.cdp.codpattern.command;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentDiagnostics;
import com.cdp.codpattern.app.match.management.MapDeletionCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DoctorCommandGameTests {
    private DoctorCommandGameTests() {}

    @GameTest(template = "empty", batch = "cdp_doctor")
    public static void restrictedReadOnlyReport(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var source = server.createCommandSourceStack();
        var command = server.getCommands().getDispatcher().getRoot().getChild("cdp").getChild("doctor");
        helper.assertTrue(!command.canUse(source.withPermission(1)) && command.canUse(source.withPermission(2)),
                "doctor must require administrator privileges");
        var storage = ServerMapStorage.get(server);
        var token = UUID.randomUUID();
        var mode = ModeModules.catalog().definitions().get(0).gameType();
        var before = ServerMapStorage.inspectLocks(server, mode);
        storage.holdDeployment(mode, token);
        try {
            var deletions = MapDeletionCoordinator.capacity(server);
            var players = RoomTerminationService.inspect(server);
            var failures = DeploymentDiagnostics.inspect(server);
            helper.assertTrue(server.getCommands().getDispatcher().execute(
                    "cdp doctor " + mode + " nonexisting_probe", source.withPermission(2)) == 1, "room diagnostics");
            var lines = DoctorCommand.report(server);
            String output = lines.toString();
            helper.assertTrue(output.contains("deployment_recovery=") && !output.contains(token.toString()),
                    "report must show hold count without operation ID");
            helper.assertTrue(lines.size() == ModeModules.catalog().modules().size()
                    + ModeModules.catalog().definitions().size() + 3, "missing report rows");
            helper.assertTrue(storage.deploymentPending(mode) && deletions.equals(MapDeletionCoordinator.capacity(server))
                    && players.equals(RoomTerminationService.inspect(server)) && failures.equals(DeploymentDiagnostics.inspect(server)),
                    "reading diagnostics must not create a service, modify a ledger or resolve a hold");
        } finally {
            storage.releaseDeployment(mode, token);
        }
        helper.assertTrue(before.equals(ServerMapStorage.inspectLocks(server, mode)), "prior locks changed");
        helper.succeed();
    }
}
