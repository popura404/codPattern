package com.cdp.codpattern.client.gui.map.deploy;

import static com.cdp.codpattern.app.match.deployment.DeploymentBatch.supportingFloor;

import com.cdp.codpattern.app.match.deployment.DeploymentBatch;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProblem;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentReview.Choice;
import net.minecraft.client.resources.language.I18n;

import java.util.*;
import java.util.function.BiConsumer;

import static com.cdp.codpattern.client.gui.map.deploy.DeploymentHud.t;
import static com.cdp.codpattern.client.gui.map.deploy.ElementOptions.label;

/** Built only when opening a review. A page scroll reuses the captured rows and targets. */
final class ElementInspection {
    private ElementInspection() {}
    private record Key(String layer, String scope) {}
    private static final class Totals {
        int added, removed, modified, reordered, repaired;
        boolean cleared;
    }

    static List<Choice> changes(ElementDraft draft) {
        var result = new ArrayList<Choice>();
        var descriptor = draft.descriptor();
        var delta = draft.delta();
        if (delta.range() != null) {
            String old = AreaForm.pos(draft.base().first()) + " / " + AreaForm.pos(draft.base().second());
            String next = AreaForm.pos(delta.range().first()) + " / " + AreaForm.pos(delta.range().second());
            result.add(new Choice(t("range_resize") + "   " + old + "   →   " + next, true, null));
        }
        var groups = new LinkedHashMap<Key, Totals>();
        var before = new HashMap<String, Element>();
        for (var e : draft.base().elements()) before.put(e.id(), e);
        var affected = new HashSet<String>();
        for (var e : draft.elements()) {
            var previous = before.remove(e.id());
            if (e.equals(previous)) continue;
            var totals = groups.computeIfAbsent(new Key(e.layer(), e.scope()), k -> new Totals());
            if (previous == null) totals.added++;
            else totals.modified++;
            if (descriptor.layer(e.layer()).actions().contains(Action.REPAIR)) affected.add(e.id());
        }
        for (var e : before.values()) {
            groups.computeIfAbsent(new Key(e.layer(), e.scope()), k -> new Totals()).removed++;
            if (descriptor.layer(e.layer()).actions().contains(Action.REPAIR)) affected.add(e.id());
        }
        for (var edit : delta.edits()) {
            var key = new Key(edit.key().layer(), edit.key().scope());
            switch (edit.action()) {
                case REORDER -> groups.computeIfAbsent(key, k -> new Totals()).reordered++;
                case CLEAR -> groups.computeIfAbsent(key, k -> new Totals()).cleared = true;
                case REPAIR -> {
                    groups.computeIfAbsent(key, k -> new Totals()).repaired++;
                    affected.add(edit.key().id());
                }
                default -> { }
            }
        }
        if (!affected.isEmpty()) result.add(new Choice(t("world_impact", affected.size()), true, null));
        groups.forEach((key, totals) -> {
            var layer = descriptor.layer(key.layer());
            String name = label(descriptor, layer.section()) + "   /   " + label(descriptor, key.layer()) + "   /   "
                    + label(descriptor, key.scope());
            String text = name + "    " + t("element_delta", totals.added, totals.removed, totals.modified,
                    totals.reordered, totals.repaired);
            if (totals.cleared) text += "    ·   " + t("clear");
            result.add(new Choice(text, false, null));
        });
        if (!draft.pending().isEmpty()) result.add(new Choice(t("pending_anchors", draft.pending().size()), true, null));
        if (result.isEmpty() && !draft.conflict()) result.add(new Choice(t("no_changes"), false, null));
        return result;
    }

    static List<Choice> problems(ElementDraft draft, List<DeploymentProblem> server, BiConsumer<String, String> locate) {
        var result = new ArrayList<Choice>();
        var descriptor = draft.descriptor();
        var ids = new HashMap<String, Element>();
        for (var e : draft.elements()) ids.put(e.id(), e);
        var area = draft.selection() == null ? draft.bounds() : draft.selection().data();
        if (area.first() != null && area.second() != null) {
            for (var e : draft.elements()) {
                for (var anchor : e.anchors().entrySet()) {
                    var pos = anchor.getValue();
                    var a = area.first();
                    var b = area.second();
                    if (outside(pos.getX(), a.getX(), b.getX()) || outside(pos.getY(), a.getY(), b.getY())
                            && !supportingFloor(descriptor, descriptor.layer(e.layer()), anchor.getKey(), pos.getY(),
                            Math.min(a.getY(), b.getY()))
                            || outside(pos.getZ(), a.getZ(), b.getZ())) {
                        result.add(issue(draft, e, anchor.getKey(), t("out_of_bounds"), locate));
                        break;
                    }
                }
            }
        }
        for (var e : draft.elements()) {
            for (var field : descriptor.layer(e.layer()).fields()) {
                if (!field.visible(e.fields())) continue;
                var values = e.fields().getOrDefault(field.id(), List.of());
                if (field.required() && (values.isEmpty() || values.get(0).isBlank()))
                    result.add(issue(draft, e, field.id(), t("field_required"), locate));
                else if (!field.target().isEmpty() && values.stream().anyMatch(id ->
                        !ids.containsKey(id) || !ids.get(id).layer().equals(field.target())))
                    result.add(issue(draft, e, field.id(), t("reference"), locate));
            }
        }
        for (DeploymentProblem p : server) {
            String reason = I18n.exists(p.translationKey()) ? I18n.get(p.translationKey(), p.args().toArray())
                    : DeploymentReview.reason(p.code());
            if (p.severity() == DeploymentProblem.Severity.NOT_READY) reason = t("saved_not_ready") + "   ·   " + reason;
            result.add(issue(draft, ids.get(p.element()), p.field(), reason, locate));
        }
        if (!draft.pending().isEmpty()) result.add(new Choice(t("pending_anchors", draft.pending().size()), false, null));
        if (result.isEmpty() && draft.selection() == null && !draft.issue().isEmpty() && !"no_changes".equals(draft.issue())) {
            try {
                DeploymentBatch.apply(descriptor, draft.base(), draft.delta(), (layer, previous, edit) -> {});
                result.add(new Choice(DeploymentReview.reason(draft.issue()), false, null));
            } catch (DeploymentBatch.Rejected invalid) {
                result.add(issue(draft, ids.get(invalid.id), invalid.field, DeploymentReview.reason(invalid.getMessage()), locate));
            }
        }
        return result;
    }

    private static boolean outside(int n, int a, int b) { return n < Math.min(a,b) || n > Math.max(a,b); }

    private static Choice issue(ElementDraft draft, Element e, String field, String message,
                                BiConsumer<String,String> locate) {
        var descriptor = draft.descriptor();
        String name = field.isEmpty() ? "" : label(descriptor, field) + "    ";
        if (e == null) return new Choice(name + message, false, null);
        String text = label(descriptor, e.layer()) + "    " + name + "·    " + message + "    ·    "
                + ElementOptions.describe(descriptor, e);
        return new Choice(text, false, () -> locate.accept(e.id(), field));
    }
}
