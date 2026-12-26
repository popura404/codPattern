package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.network.map.MapAdminData.DetailRow;

import java.util.List;
import java.util.function.BiConsumer;

/** One response per accepted detail. A refresh of the same room also retires the previous callback. */
final class MapDeploymentSummary {
    @FunctionalInterface interface Request {
        boolean send(RoomId room, String revision, BiConsumer<DeploymentSummary, String> reply);
    }

    private DetailRow target;
    private long generation;
    private DeploymentSummary value;

    void clear() {
        generation++;
        target = null;
        value = null;
    }

    DeploymentSummary forDetail(DetailRow current) {
        return current == target ? value : null;
    }

    void load(DetailRow detail, Request request, Runnable changed) {
        clear();
        if (detail == null || detail.revision().isBlank() || !detail.teams().isEmpty()) return;
        target = detail;
        var room = detail.summary().roomId();
        String revision = detail.revision();
        long token = generation;
        value = new DeploymentSummary(List.of(), "loading");
        boolean sent = request.send(room, revision, (result, error) -> {
            if (generation != token || target != detail || !room.equals(target.summary().roomId())
                    || !revision.equals(target.revision())) return;
            generation++;
            value = result != null ? result : new DeploymentSummary(List.of(), switch (error) {
                case "unsupported" -> "unavailable";
                case "stale" -> "stale";
                default -> "error";
            });
            changed.run();
        });
        if (!sent && generation == token) value = new DeploymentSummary(List.of(), "unavailable");
    }
}
