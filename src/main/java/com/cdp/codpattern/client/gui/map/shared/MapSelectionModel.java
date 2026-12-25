package com.cdp.codpattern.client.gui.map.shared;

import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Only navigation hints are shared. Never use a remembered room as authorization or a write target. */
public final class MapSelectionModel {
    private static final LinkedHashMap<String, Recent> RECENT = new LinkedHashMap<>(16, .75f, true);
    private final Recent recent;
    private final String key;

    private static final class Recent {
        final Map<String, RoomId> rooms = new LinkedHashMap<>();
        String mode = "";
    }

    public MapSelectionModel(String scope) {
        key = scope;
        recent = RECENT.computeIfAbsent(Objects.requireNonNull(scope), key -> new Recent());
        if (RECENT.size() > 64) RECENT.remove(RECENT.keySet().iterator().next());
    }

    public String key() { return key; }
    public static String scope() {
        var mc = Minecraft.getInstance();
        var integrated = mc.getSingleplayerServer();
        var remote = mc.getCurrentServer();
        String server = integrated != null
                ? "local:" + integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                : remote != null ? "server:" + remote.ip : "connection:" + System.identityHashCode(mc.getConnection());
        return (mc.player == null ? mc.getUser().getName() : mc.player.getUUID().toString()) + "/" + server + "/" + MapToolsClient.world();
    }

    public static MapSelectionModel current() { return new MapSelectionModel(scope()); }
    String mode() { return recent.mode; }
    void mode(String id) { recent.mode = id; }
    RoomId preferred(String id) { return recent.rooms.get(id.isEmpty() ? recent.mode : id); }

    void remember(RoomId room) {
        recent.mode = room.gameType();
        recent.rooms.put(room.gameType(), room);
    }

    void remove(RoomId room) { recent.rooms.remove(room.gameType(), room); }
}
