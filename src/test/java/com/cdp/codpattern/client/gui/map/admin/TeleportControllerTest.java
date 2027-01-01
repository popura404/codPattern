package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.network.map.MapAdminData.*;
import com.cdp.codpattern.network.map.MapAdminRequestPacket;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.*;
import static com.cdp.codpattern.network.map.MapAdminResponsePacket.Code.*;

public final class TeleportControllerTest {
    public static void main(String[] args) {
        var out = new ArrayDeque<MapAdminRequestPacket>();
        var clock = new AtomicLong();
        var catalog = new MapCatalogController(new MapSelectionModel("world/one"), out::add);
        var form = new TeleportController(catalog, out::add, clock::get);
        var room = new RoomId("frontline", "old");
        var position = new EndPoint("minecraft:overworld", new BlockPos(1, 2, 3), 55, 0);
        var defaults = new EndPoint("minecraft:the_nether", new BlockPos(-5, 61, 8), -63, 0);
        var settings = new TeleportSettings(room, Optional.empty(), Optional.of(defaults), position, "r1", true, "", true);
        var global = new TeleportSettings(null, Optional.of(defaults), Optional.of(defaults), position, "d1", true, "", true);
        catalog.follow(room);
        out.remove();
        form.open(room);
        var read = out.remove();
        check(!form.accept(MapAdminResponsePacket.teleport(read, OK, "", global)));
        check(form.accept(MapAdminResponsePacket.teleport(read, OK, "", settings)));
        check(!form.dirty() && !form.canSave() && form.canFillDefault());
        form.fillDefault();
        var fill = out.remove();
        check(fill.operation() == DEFAULTS && fill.room() == null);
        form.accept(MapAdminResponsePacket.teleport(fill, OK, "", global));
        check(form.canSave() && form.x().equals("-5") && out.isEmpty());
        form.current();
        form.accept(MapAdminResponsePacket.position(out.remove(), position));
        check(form.canSave() && form.x().equals("1") && out.isEmpty());
        form.edit("minecraft:overworld", "9", "-", "44", "NaN");
        form.save();
        check(form.dirty() && !form.canSave() && out.isEmpty());
        form.close();
        form.open(null);
        form.accept(MapAdminResponsePacket.teleport(out.remove(), OK, "", global));
        check(!form.dirty() && form.x().equals("-5"));
        form.edit("minecraft:the_nether", "17", "64", "0", "540");
        form.save();
        form.save();
        var save = out.remove();
        check(out.isEmpty() && save.operation() == SAVE_DEFAULTS && save.endPoint().yaw() == -180
                && save.endPoint().pitch() == 0 && save.expectedRevision().equals("d1"));
        clock.set(15_001);
        check(form.tick() && out.size() == 1);
        var verify = out.remove();
        check(verify.operation() == DEFAULTS && !form.accept(MapAdminResponsePacket.teleport(save, OK, "", global)));
        form.accept(MapAdminResponsePacket.teleport(verify, OK, "", global));
        check(form.dirty() && form.x().equals("17"));
        var next = new TeleportController(catalog, out::add);
        next.open(room);
        next.accept(MapAdminResponsePacket.teleport(out.remove(), OK, "", settings));
        check(next.y().equals("-") && next.yaw().equals("NaN") && !next.canSave());
        next.edit("minecraft:overworld", "10000", "45", "15", "-725");
        next.save();
        var local = out.remove();
        check(local.operation() == SAVE_END_POINT && local.room().equals(room) && local.endPoint().yaw() == -5);
        next.accept(MapAdminResponsePacket.teleport(local, STALE, "", settings));
        check(next.dirty() && next.x().equals("10000") && next.statusKey().equals("stale"));
        next.discard();
        check(!next.dirty() && form.dirty());
        System.out.println("PASS independent map/default drafts, stale edits and unknown write outcomes");
        check(!form.canClear() && !next.canClear() && out.isEmpty());
        var customized = new TeleportSettings(room, Optional.of(position), Optional.of(defaults), position, "r2", true, "", true);
        next.open(room);
        next.accept(MapAdminResponsePacket.teleport(out.remove(), OK, "", customized));
        check(next.canClear());
        next.edit("minecraft:overworld", "2", "4", "1", "0");
        next.clear();
        check(!next.canClear() && out.isEmpty());
        next.discard();
        next.clear();
        next.clear();
        var clear = out.remove();
        check(clear.equals(MapAdminRequestPacket.clearEndPoint(catalog.session(), clear.requestId(), room, "r2"))
                && out.isEmpty() && !next.canClear());
        next.accept(MapAdminResponsePacket.teleport(clear, OK, "saved", settings));
        check(!next.canClear() && next.settings().point().isEmpty() && next.canFillDefault() && !next.dirty());
        System.out.println("PASS map override clear only when selected, configured, clean and idle");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
