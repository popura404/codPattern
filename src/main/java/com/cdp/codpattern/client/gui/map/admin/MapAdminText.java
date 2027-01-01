package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.app.match.deployment.api.DeploymentSummary;
import com.cdp.codpattern.client.gui.map.admin.MapAdminView.*;
import com.cdp.codpattern.network.map.MapAdminData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation.*;

/** Text is resolved before crossing the UI thread boundary. Reuse translated rows while typing. */
final class MapAdminText {
    private static final String ADMIN = "screen.codpattern.map_admin.";
    private static final String TELEPORT = "screen.codpattern.end_teleport.";
    private Map<String, String> labels;
    private List<MapAdminData.MapRow> previous;
    private List<Row> rows;
    private DeploymentSummary lastSummary;
    private String summaryText;

    static String m(String suffix, Object... args) { return I18n.get(ADMIN + suffix, args); }
    static String t(String suffix, Object... args) { return I18n.get(TELEPORT + suffix, args); }
    private static String mode(String key, String fallback) {
        return !key.isEmpty() && I18n.exists(key) ? I18n.get(key) : fallback;
    }

    void localize() {
        var strings = new HashMap<String, String>();
        for (String key : List.of("title", "search", "refresh", "back", "save", "force_end", "retry_end",
                "delete", "retry_deletion", "cancel_deletion", "confirm", "cancel", "name", "deployment",
                "tasks", "maintenance", "keep", "discard", "continue", "world", "rotation", "global"))
            strings.put(key, m(key));
        for (String key : List.of("map_tab", "basic_tab", "global_note", "map_note", "current", "global", "save", "clear"))
            strings.put("tp." + key, t(key));
        labels = Map.copyOf(strings);
        previous = null;
        lastSummary = null;
    }

    MapAdminView view(MapAdminController admin, TeleportController tp, Prompt prompt, long input,
                      DeploymentSummary summary) {
        var c = admin.catalog();
        var window = Minecraft.getInstance().getWindow();
        if (previous != c.visible()) {
            previous = c.visible();
            rows = previous.stream().map(row -> new Row(row.roomId(), mode(row.modeNameKey(), row.roomId().gameType())
                    + "   ·   " + m("status." + row.status()))).toList();
        }
        var choices = new ArrayList<Choice>();
        choices.add(new Choice("", m("all_modes")));
        for (var row : c.modes()) choices.add(new Choice(row.id(), mode(row.displayNameKey(), row.id())));
        String filter = choices.stream().filter(choice -> choice.id().equals(c.filter()))
                .map(Choice::name).findFirst().orElse(c.filter());
        var d = c.detail();
        var room = c.selected();
        String title = room == null ? m("select") : room.mapName();
        String state = d == null ? "" : m("status." + (admin.deleting() ? "deletion_pending" : d.summary().status()));
        String reason = d == null ? "" : blocked(d.summary().disabledReason());
        String content = d == null ? m(c.loadingDetail() ? "loading_detail" : c.statusKey()) : basics(d);
        String footer = admin.actionResult().isEmpty() ? m(admin.statusKey())
                : m("result." + admin.actionResult().toLowerCase(Locale.ROOT));
        if (c.partialErrors() > 0) footer += "   ·   " + m("partial", c.partialErrors());
        boolean editing = admin.ready() && !admin.deleting() && d.summary().canRename();
        String hint = "";
        if (editing && admin.dirtyName()) {
            var validation = admin.validation();
            hint = validation.valid() ? m("normalized", validation.normalized())
                    : m("name_hint." + validation.status().name().toLowerCase(Locale.ROOT));
        }
        return new MapAdminView(window.getWidth(), window.getHeight(), input, room,
                tp.active() && tp.settings() != null ? tp.settings().revision() : d == null ? "" : d.revision(),
                labels, filter, List.copyOf(choices), c.search(), rows, m("total", rows.size(), c.maps().size()),
                m(c.loadingList() ? "loading" : "empty"), title, state, content,
                d == null ? "" : deployment(d, summary), d == null ? "" : end(d), d == null ? "" : tasks(admin), reason,
                admin.name(), hint, admin.can(RENAME), editing, !admin.busy() && !tp.busy() && !c.loadingList(),
                admin.can(FORCE_END), admin.recovery() != null, admin.can(DELETE), admin.deleting(),
                admin.can(DELETE_RETRY), admin.can(DELETE_CANCEL), admin.can(END_POINT_DETAIL),
                tp.active() ? form(tp) : null, prompt, footer);
    }

    private static String blocked(String key) {
        if (key.isBlank()) return "";
        return I18n.exists(ADMIN + "disabled." + key) ? m("disabled." + key) : m("error");
    }

    private static String basics(MapAdminData.DetailRow d) {
        if (d.revision().isEmpty()) return m("map_unavailable");
        String phase = "screen.codpattern.room.phase." + d.lifecycleStateKey().toLowerCase(Locale.ROOT);
        return m("mode", mode(d.summary().modeNameKey(), d.summary().roomId().gameType()))
                + "     ·     " + m("lifecycle", mode(phase, I18n.get(d.lifecycleStateKey())))
                + "\n" + m("dimension", d.dimensionId()) + "     ·     " + m("size", d.sizeX(), d.sizeY(), d.sizeZ())
                + "\n" + m("first_corner", pos(d.pos1())) + "     ·     " + m("second_corner", pos(d.pos2()))
                + "\n" + m("revision", d.revision().substring(0, Math.min(12, d.revision().length())));
    }

    private String deployment(MapAdminData.DetailRow d, DeploymentSummary summary) {
        if (summary != null) {
            if (lastSummary != summary) {
                var provider = ModeModules.catalog().deploymentProvider(d.summary().roomId().gameType());
                summaryText = provider.map(p -> describe(p.descriptor(), summary)).orElseGet(() -> m("summary.unavailable"));
                lastSummary = summary;
            }
            return summaryText;
        }
        return d.teams().stream().map(team -> {
            String name = mode("screen.codpattern.room.team." + team.name(), team.name());
            String line = name + "    " + m("initial", team.initial());
            if (team.dynamic() >= 0) line += "    " + m("dynamic", team.dynamic());
            if (team.initial() == 0) line += "    " + m("missing_initial");
            else if (team.dynamic() == 0) line += "    " + m("fallback");
            return line;
        }).collect(Collectors.joining("\n"));
    }

    private static String describe(DeploymentDescriptor descriptor, DeploymentSummary summary) {
        String prefix = "deployment." + descriptor.id().getNamespace() + "." + descriptor.id().getPath() + ".";
        var lines = new ArrayList<String>();
        switch (summary.status()) {
            case "loading", "unavailable", "error", "stale" -> { return m("summary." + summary.status()); }
            case "ready", "not_ready" -> lines.add(m("summary." + summary.status()));
        }
        if (summary.counts().isEmpty()) lines.add(m("summary.unavailable"));
        var layers = descriptor.layers().stream().collect(Collectors.toMap(DeploymentDescriptor.Layer::id, l -> l));
        String lastSection = "";
        for (var row : summary.counts()) {
            var layer = layers.get(row.layer());
            if (layer == null || !layer.keys().contains(row.scope()) || row.count() > layer.max()) return m("summary.error");
            if (!lastSection.equals(layer.section())) {
                lastSection = layer.section();
                lines.add(mode(prefix + lastSection, lastSection));
            }
            String label = mode(prefix + row.layer(), row.layer());
            String scope = switch (layer.scope()) {
                case GLOBAL -> "";
                case SHARED -> m("summary.shared");
                case ROLE -> mode(prefix + row.scope(), row.scope());
                case TEAM -> mode(prefix + row.scope(), mode("screen.codpattern.room.team." + row.scope(), row.scope()));
            };
            if (!scope.isEmpty()) label += " · " + scope;
            lines.add("    " + label + "    " + row.count());
        }
        return String.join("\n", lines);
    }

    private static String end(MapAdminData.DetailRow d) {
        if (!d.endPointSupported()) return m("end_point_unsupported");
        return d.endPoint().map(MapAdminText::position).orElseGet(() -> m("end_point_unset"));
    }

    private static String pos(BlockPos p) { return p.getX() + ", " + p.getY() + ", " + p.getZ(); }
    private static String position(MapAdminData.EndPoint p) {
        return p.dimensionId() + "    " + pos(p.position()) + "    " + m("end_orientation", p.yaw(), p.pitch());
    }

    private static String tasks(MapAdminController admin) {
        var lines = new ArrayList<String>();
        var recovery = admin.recovery();
        if (recovery != null) lines.add(m("pending_counts", recovery.online(), recovery.offline(), recovery.entities()));
        var task = admin.deletion();
        if (task != null) {
            lines.add(m("deletion_counts", task.members() - task.spectators(), task.spectators()));
            if (task.id() != null) {
                lines.add(m("deletion." + task.stage()) + "   ·   " + m("deletion_reason." +
                        (task.reason().isEmpty() ? "none" : task.reason())));
                lines.add(m("pending_counts", task.onlinePending(), task.offlinePending(), task.entitiesPending()));
                lines.add(task.id().toString());
            }
        }
        return String.join("\n", lines);
    }

    private static Form form(TeleportController tp) {
        boolean global = tp.room() == null;
        String title = global ? m("global") : t("map_title", tp.room().mapName());
        String message = t(tp.statusKey());
        var settings = tp.settings();
        if (settings != null) {
            if (!global && !settings.defaultsAvailable()) message += "\n" + t("defaults_unavailable");
            else if (!global && settings.defaultPoint().isEmpty()) message += "\n" + t("global_unset");
            if (!settings.editable() && !"unsupported".equals(settings.reason())) message += "\n" + blocked(settings.reason());
            if (settings.point().isPresent()) message += "\n" + m("saved_position", position(settings.point().get()));
        }
        return new Form(global, title, tp.dimension(), tp.x(), tp.y(), tp.z(), tp.yaw(), message,
                tp.editable(), tp.canFillDefault(), tp.canSave(), tp.canClear(), tp.busy());
    }

    Prompt confirmation(MapAdminController admin) {
        var intent = admin.confirmation();
        var room = intent.room();
        String mode = mode(admin.catalog().detail().summary().modeNameKey(), room.gameType());
        var preview = intent.preview();
        String heading = switch (intent.operation()) {
            case FORCE_END -> m("confirm_end_title");
            case DELETE_CANCEL -> m("cancel_deletion");
            case DELETE_RETRY -> m("retry_deletion");
            default -> m("confirm_delete_title");
        };
        String question = switch (intent.operation()) {
            case FORCE_END -> m("confirm_end", room.mapName(), mode);
            case DELETE_CANCEL -> m("confirm_cancel_deletion");
            default -> m("confirm_delete_occupied", room.mapName(), mode,
                    preview == null ? 0 : preview.members() - preview.spectators(), preview == null ? 0 : preview.spectators(),
                    preview == null ? 0 : preview.onlinePending() + preview.offlinePending());
        };
        return new Prompt(Action.ACCEPT, heading + "   ·   " + mode + " / " + room.mapName(), question + "\n\n"
                + (preview != null && preview.id() != null ? m("task_id", preview.id()) : m("round", intent.generation())));
    }
}
