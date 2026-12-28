package com.cdp.codpattern.command;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.DeploymentDiagnostics;
import com.cdp.codpattern.app.match.management.MapDeletionCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Only inspect loaded services. In particular, never allocate a generation or start a repair here. */
final class DoctorCommand {
    private DoctorCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> buildCommand() {
        return Commands.literal("doctor").requires(source -> source.hasPermission(2)).executes(context -> {
            var source = context.getSource();
            for (var line : report(source.getServer())) source.sendSuccess(() -> line, false);
            return 1;
        }).then(Commands.argument("mode", StringArgumentType.string())
                .then(Commands.argument("map", StringArgumentType.string()).executes(context -> {
                    var source = context.getSource();
                    var server = source.getServer();
                    String mode = ModeModules.catalog().canonicalize(StringArgumentType.getString(context, "mode"));
                    String name = StringArgumentType.getString(context, "map");
                    if (name.isBlank() || mode.isBlank() || ModeModules.catalog().findDefinition(mode).isEmpty()) {
                        source.sendFailure(line("unknown"));
                        return 0;
                    }
                    var room = RoomId.of(mode, name);
                    var summary = line("locks", ServerMapStorage.inspectLocks(server, mode),
                            MapDeletionCoordinator.inspectStage(server, room), RoomTerminationService.inspectRoom(server, room));
                    source.sendSuccess(() -> summary, false);
                    return 1;
                })));
    }

    private static Component line(String key, Object... values) {
        return Component.translatable("command.codpattern.doctor." + key, values);
    }

    static List<Component> report(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Diagnostics off server thread");
        var catalog = ModeModules.catalog();
        List<Component> lines = new ArrayList<>();
        for (var module : catalog.modules()) {
            var id = module.id();
            var version = ModList.get().getModContainerById(id.getNamespace())
                    .map(mod -> mod.getModInfo().getVersion().toString()).orElse("-");
            lines.add(line("module", id.toString(), version));
        }
        for (var mode : catalog.definitions()) {
            var id = mode.gameType();
            String abilities = catalog.deploymentProvider(id).map(provider -> {
                var desc = provider.descriptor();
                var keyboard = desc.keyboard().stream().map(Enum::name).sorted().collect(Collectors.joining(","));
                var bound = desc.tools().stream().flatMap(tool -> tool.access().stream()).map(Enum::name)
                        .distinct().sorted().collect(Collectors.joining(","));
                return "v" + desc.version() + " keyboard=[" + keyboard + "] tools=[" + bound + "]";
            }).orElse("-");
            lines.add(line("mode", id, abilities, ServerMapStorage.inspectLocks(server, id)));
        }
        lines.add(MapDeletionCoordinator.capacity(server)
                .map(c -> line("deletion", c.active(), c.activeLimit(), c.retained(), c.historyLimit(), c.corrupt()))
                .orElseGet(() -> line("unloaded", "deletion")));
        lines.add(RoomTerminationService.inspect(server)
                .map(r -> line("recovery", r.pendingRooms(), r.onlinePending(), r.offlinePending(), r.pendingEntities(),
                        r.pendingTransfers(), r.failedPlayers(), r.failedRooms(), r.loadFailed(), r.failureStages().toString()))
                .orElseGet(() -> line("unloaded", "recovery")));
        var stats = DeploymentDiagnostics.inspect(server);
        lines.add(line("deployment", stats.rejected(), stats.oldHandleSessions(), stats.failedWrites(), stats.lastFailure(), stats.failureTick(),
                new TreeMap<>(stats.expired()).toString()));
        return List.copyOf(lines);
    }
}
