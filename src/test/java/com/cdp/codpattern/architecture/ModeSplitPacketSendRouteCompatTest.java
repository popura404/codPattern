package com.cdp.codpattern.architecture;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Executable source-level characterization of packet authorization, threading, and recipients. */
public final class ModeSplitPacketSendRouteCompatTest {
    private static final Path REGISTRATION =
            Path.of("docs/mode-split/phase0/packet-registration-baseline.tsv");
    private static final Path ROUTES =
            Path.of("docs/mode-split/phase0/packet-send-route-baseline.tsv");
    private static final Path PACKAGE_RELOCATIONS =
            Path.of("docs/mode-split/physical/round2/SPLIT_PACKAGE_RELOCATION_PROPOSAL.tsv");

    private ModeSplitPacketSendRouteCompatTest() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, PacketRegistration> packets = readPacketRegistrations();
        verifyEveryPacketHandlerThreadContract(packets);
        verifyReviewableRouteManifest(packets);
        verifyRoomListRoutes();
        verifyDispatchRoutes();
        verifyTdmRosterRoutes();
        verifyZombiesRosterRoutes();
        System.out.println("PASS mode split packet send-route baseline: 58 handler contracts, 12 recipient routes");
    }

    private static void verifyEveryPacketHandlerThreadContract(Map<String, PacketRegistration> packets)
            throws IOException {
        require(packets.size() == 58, "packet registration baseline must contain 58 classes");
        Map<String, String> runtimeClassNames = readAuthorizedRuntimeClassNames();
        long c2s = 0;
        for (PacketRegistration packet : packets.values()) {
            String source = source(runtimeClassNames.getOrDefault(packet.className(), packet.className()));
            require(source.contains("enqueueWork("),
                    packet.className() + " must continue scheduling handler work");
            require(source.contains("setPacketHandled(true)"),
                    packet.className() + " must continue marking the packet handled");
            if (packet.direction().equals("C2S")) {
                c2s++;
                require(source.contains("getSender()"),
                        packet.className() + " C2S handler must derive authority from the network sender");
            }
        }
        require(c2s == 28, "C2S handler count must remain 28");
    }

    private static void verifyReviewableRouteManifest(Map<String, PacketRegistration> packets) throws IOException {
        List<String> rows = dataLines(ROUTES);
        require(rows.size() == 12, "send-route baseline must contain 12 characterized routes");
        List<String> expectedIds = List.of(
                "room-list-request", "room-list-subscribe", "room-list-unsubscribe",
                "roster-resync-dispatch", "roster-preview-dispatch",
                "tdm-roster-full", "tdm-roster-delta", "tdm-roster-resync", "tdm-roster-preview",
                "zombies-roster-full", "zombies-roster-resync", "zombies-roster-preview");
        List<String> actualIds = new ArrayList<>();
        for (String row : rows) {
            String[] fields = row.split("\\t", -1);
            require(fields.length == 7, "invalid send-route row: " + row);
            actualIds.add(fields[0]);
            PacketRegistration packet = packets.get(fields[1]);
            require(packet != null, "route references an unregistered packet: " + fields[1]);
            require(packet.direction().equals(fields[2]),
                    "route direction differs from packet registration for " + fields[0]);
            for (int i = 3; i < fields.length; i++) {
                require(!fields[i].isBlank(), "blank send-route contract field for " + fields[0]);
            }
        }
        require(actualIds.equals(expectedIds), "send-route review order drifted: " + actualIds);
    }

    private static void verifyRoomListRoutes() throws IOException {
        requireTokens(source("com.cdp.codpattern.network.match.RequestRoomListPacket"),
                "ServerPlayer player = ctx.get().getSender();",
                "if (player != null)",
                "syncRoomListToClient(player)");
        requireTokens(source("com.cdp.codpattern.network.match.SubscribeRoomListPacket"),
                "ServerPlayer player = ctx.get().getSender();",
                "subscribeLobbySummary(player)");
        requireTokens(source("com.cdp.codpattern.network.match.UnsubscribeRoomListPacket"),
                "ServerPlayer player = ctx.get().getSender();",
                "unsubscribeLobbySummary(player)");

        String manager = source("com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager");
        requireTokens(manager,
                "lobbySubscribers.put(player.getUUID(), player.connection);",
                "syncRoomListToClient(player);",
                "lobbySubscribers.remove(player.getUUID(), player.connection)",
                "lobbySubscribers.entrySet().removeIf(",
                "online == null || online.connection != subscriber.getValue()",
                "instance.unsubscribeLobbySummary(player);",
                "instance.clear();",
                "for (UUID subscriberId : lobbySubscribers.keySet())",
                "ModNetworkChannel.sendToPlayer(packet, player);");
    }

    private static void verifyDispatchRoutes() throws IOException {
        String resync = source("com.cdp.codpattern.network.match.RequestRoomRosterResyncPacket");
        requireTokens(resync,
                "ServerPlayer player = ctx.get().getSender();",
                ".findPlayerRosterPort(player)",
                ".ifPresent(port -> port.requestRosterResync(player))");

        String preview = source("com.cdp.codpattern.network.match.RequestRoomPreviewRosterPacket");
        requireTokens(preview,
                "ServerPlayer player = ctx.get().getSender();",
                "if (player == null || roomKey.isBlank())",
                "roomId = RoomId.decode(roomKey);",
                ".findRoomRosterPort(roomId)",
                ".ifPresent(port -> port.requestRosterPreview(player))");
    }

    private static void verifyTdmRosterRoutes() throws IOException {
        String source = source("com.cdp.codpattern.compat.fpsmatch.map.CodTdmClientSyncCoordinator");
        requireTokens(source,
                "rosterCoordinator.requestResync(player);",
                "return currentRecipients().containsKey(requester.getUUID());",
                "rosterCoordinator.requestPreview(player);",
                "new RoomPreviewRosterPacket(roomKey, version, snapshot)",
                "for (ServerPlayer player : port.getJoinedPlayers())",
                "for (ServerPlayer player : port.getSpectatorPlayers())",
                "new TeamPlayerListPacket(roomKey, version, snapshot)",
                "new RoomPlayerDeltaPacket(roomKey, version, updates)");

        int previewMethod = source.indexOf("void requestRosterPreview(ServerPlayer player)");
        int recipientsMethod = source.indexOf("private Map<UUID, ServerPlayer> currentRecipients", previewMethod);
        require(previewMethod >= 0 && recipientsMethod > previewMethod,
                "TDM preview method boundary must remain discoverable");
        String previewBody = source.substring(previewMethod, recipientsMethod);
        require(!previewBody.contains("currentRecipients()") && !previewBody.contains("containsKey(player.getUUID())"),
                "TDM requester-only preview must not acquire the live-recipient membership gate");
    }

    private static void verifyZombiesRosterRoutes() throws IOException {
        String factory = source("com.cdp.codpattern.compat.fpsmatch.map.zombies.ZombiesRoomHandleFactory");
        requireTokens(factory,
                "return requester != null && map.hasSurvivor(requester.getUUID());",
                "rosterCoordinator.requestResync(player);",
                "public void requestRosterPreview(ServerPlayer player)",
                "rosterCoordinator.requestPreview(player);",
                "new RoomPreviewRosterPacket(roomKey, version, snapshot)",
                "return map.survivorPlayers();",
                "new TeamPlayerListPacket(roomKey, version, snapshot)",
                "for (ServerPlayer survivor : recipients)",
                "for (ServerPlayer player : map.survivorPlayers())");

        int previewMethod = factory.indexOf("public void requestRosterPreview(ServerPlayer player)");
        int runtimeMethod = factory.indexOf("public ModeRuntimeStateSnapshot runtimeStateSnapshot", previewMethod);
        require(previewMethod >= 0 && runtimeMethod > previewMethod,
                "Zombies preview method boundary must remain discoverable");
        String previewBody = factory.substring(previewMethod, runtimeMethod);
        require(!previewBody.contains("hasSurvivor"),
                "Zombies requester-only preview must not acquire the survivor-membership gate");

        String map = source("com.cdp.codpattern.compat.fpsmatch.map.zombies.ZombiesMap");
        requireTokens(map,
                "getMapTeams().getJoinedPlayers().forEach(playerData -> playerData.getPlayer().ifPresent(players::add));",
                "Set<UUID> survivorPlayerIds()",
                "Set<UUID> onlineSurvivorPlayerIds()");
    }

    private static Map<String, PacketRegistration> readPacketRegistrations() throws IOException {
        Map<String, PacketRegistration> packets = new LinkedHashMap<>();
        for (String row : dataLines(REGISTRATION)) {
            String[] fields = row.split("\\t", -1);
            require(fields.length == 6, "invalid packet registration row: " + row);
            PacketRegistration previous = packets.put(fields[2], new PacketRegistration(fields[1], fields[2]));
            require(previous == null, "duplicate packet class in registration baseline: " + fields[2]);
        }
        return packets;
    }

    private static Map<String, String> readAuthorizedRuntimeClassNames() throws IOException {
        require(Files.isRegularFile(PACKAGE_RELOCATIONS),
                "authorized Round 2 package relocation map is missing");
        Map<String, String> oldToRelocated = new HashMap<>();
        int lineNumber = 0;
        for (String rawLine : Files.readAllLines(PACKAGE_RELOCATIONS, StandardCharsets.UTF_8)) {
            lineNumber++;
            if (rawLine.isBlank() || rawLine.startsWith("#")) {
                continue;
            }
            String[] fields = rawLine.split("\\t", -1);
            require(fields.length == 3 && !fields[0].isBlank() && !fields[1].isBlank(),
                    "invalid authorized package relocation row at "
                            + PACKAGE_RELOCATIONS + ":" + lineNumber);
            require(oldToRelocated.put(fields[0], fields[1]) == null,
                    "duplicate authorized package relocation source at "
                            + PACKAGE_RELOCATIONS + ":" + lineNumber);
        }
        require(oldToRelocated.size() == 18,
                "authorized Round 2 package relocation count drifted: " + oldToRelocated.size());
        return Map.copyOf(oldToRelocated);
    }

    private static List<String> dataLines(Path path) throws IOException {
        require(Files.isRegularFile(path), "missing Phase 0 baseline: " + path);
        return Files.readAllLines(path, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.isBlank() && !line.startsWith("#"))
                .toList();
    }

    private static String source(String className) throws IOException {
        Path path = ModeSplitVerificationRoots.productionJavaSource(className);
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static void requireTokens(String source, String... tokens) {
        for (String token : tokens) {
            require(source.contains(token), "missing send-route source token: " + token);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private record PacketRegistration(String direction, String className) {
    }
}
