package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentAction;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAction.Scope;
import com.cdp.codpattern.app.match.deployment.api.DeploymentContext;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProvider;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Public ABI, provider constraints and page-local state. The host exercises actual player sessions in GameTests. */
public final class PracticeContentTest {
    private static final DeploymentProvider PROVIDER = PracticeDeployment.INSTANCE;
    private static final RoomId ROOM = RoomId.of("practice", "Drill");
    private static final RoomId FOREIGN = RoomId.of("frontline", "Drill");
    private static int checks;

    public static void main(String[] args) {
        var descriptor = PROVIDER.descriptor();
        var expected = new DeploymentDescriptor("practice", id("practice"), 4, true, true, descriptor.layers(),
                Set.of(Access.READ, Access.CREATE, Access.SAVE, Access.RESIZE));
        check(descriptor.equals(expected) && descriptor.fingerprint().equals(expected.fingerprint()), "descriptor");
        check(descriptor.layers().size() == 12 && PROVIDER.writer().isPresent() && PROVIDER.validator().isPresent()
                && PROVIDER.resources().isPresent(), "incomplete provider");
        var map = action("map_notes", Scope.MAP, Access.SAVE, "", false);
        var global = action("global_notes", Scope.GLOBAL, Access.SAVE, "", false);
        var gate = action("gate_notes", Scope.ELEMENT, Access.SAVE, "checkpoint", false);
        var pick = action("pick", Scope.MAP, Access.SAVE, "", true);
        var inspect = action("inspect", Scope.MAP, Access.READ, "", false);
        check(PROVIDER.contentActions().equals(List.of(map, global, gate, pick, inspect)), "action contract");
        for (var action : PROVIDER.contentActions()) {
            check(!PROVIDER.contentPolicy().allows(null, action, ROOM, false), "missing player");
            check(!PROVIDER.contentPolicy().allowOutside(null, action, ROOM), "outside selection");
            check(PracticeContent.supports(action, ROOM, false), "read " + action.id());
            check(PracticeContent.supports(action, ROOM, true) == !action.equals(inspect), "write " + action.id());
            check(PracticeContent.supports(action, null, true) == action.equals(global), "no map " + action.id());
            check(!PracticeContent.supports(action, FOREIGN, false) && !PracticeContent.supports(action, FOREIGN, true),
                    "same name in foreign mode");
        }
        check(!PracticeContent.supports(action("inspect", Scope.MAP, Access.SAVE, "", false), ROOM, true),
                "forged write");
        check(!PracticeContent.supports(action("other", Scope.MAP, Access.SAVE, "", false), ROOM, false),
                "undeclared action");
        var sample = new Element("gate-16", "checkpoint", "global",
                Map.of("left", BlockPos.ZERO, "right", BlockPos.ZERO.east()), 0, 0,
                Map.of("label", List.of("Mid"), "next", List.of("gate-17")));
        var changes = new ArrayList<Map<String, List<String>>>();
        check(new GateComponent().edit(descriptor.layer("checkpoint"), sample, changes::add), "gate component");
        check(changes.size() == 1 && changes.get(0).equals(Map.of("label", List.of("Mid"),
                "next", List.of("gate-17"), "optional", List.of("true"))) && !sample.fields().containsKey("optional"),
                "preserve original and unrelated fields");

        var globalDraft = new PracticeDraft(global, context(global, null, null));
        var mapDraft = new PracticeDraft(map, context(map, ROOM, null));
        var gateDraft = new PracticeDraft(gate, context(gate, ROOM, sample));
        for (var draft : List.of(globalDraft, mapDraft, gateDraft)) {
            check(draft.notes() && !draft.dirty() && !draft.picking(), "empty draft");
            draft.edit("local");
            check(draft.dirty() && draft.note().equals("local"), "temporary note");
            draft.release();
            draft.edit("late");
            check(draft.note().isEmpty() && !draft.dirty() && !draft.notes(), "revocation cleanup");
        }
        var readOnly = new PracticeDraft(inspect, context(inspect, ROOM, null));
        readOnly.edit("forged");
        check(!readOnly.notes() && !readOnly.picking() && !readOnly.dirty(), "read-only edits");
        reject(() -> new PracticeDraft(global, context(global, ROOM, null)), "global bound to a map");
        reject(() -> new PracticeDraft(map, context(map, null, null)), "map without room");
        reject(() -> new PracticeDraft(map, context(inspect, ROOM, null)), "other action");
        reject(() -> new PracticeDraft(map, context(map, FOREIGN, null)), "other mode");
        reject(() -> new PracticeDraft(map, context(map, ROOM, sample)), "element smuggled into map");
        reject(() -> new PracticeDraft(gate, context(gate, ROOM, null)), "missing checkpoint");
        var other = new Element("gate-16", "power", "global", Map.of("pos", BlockPos.ZERO), 0, 0, Map.of());
        reject(() -> new PracticeDraft(gate, context(gate, ROOM, other)), "same id on wrong layer");

        var draft = new PracticeDraft(pick, context(pick, ROOM, null));
        check(draft.picking() && !draft.notes(), "pick only");
        int first = draft.beginPick();
        check(!draft.canPick(), "ignore repeated clicks while a request is pending");
        check(draft.completePick(first, BlockPos.ZERO) && draft.dirty(), "first sample");
        int second = draft.beginPick();
        check(!draft.completePick(second, null) && draft.position().equals(BlockPos.ZERO) && draft.canPick(),
                "cancel preserves sample and allows retry");
        int third = draft.beginPick();
        check(!draft.completePick(second, BlockPos.ZERO.east()), "late sample");
        check(draft.completePick(third, BlockPos.ZERO.north()) && draft.position().equals(BlockPos.ZERO.north()),
                "next sample");
        int last = draft.beginPick();
        draft.release();
        check(!draft.completePick(last, BlockPos.ZERO) && draft.position() == null && !draft.dirty()
                && !draft.picking(), "disconnect during selection");
        System.out.println("PracticeContentTest OK " + checks + " checks, 5 actions");
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("deployment_fixture", path);
    }

    private static DeploymentAction action(String path, Scope scope, Access access, String layer, boolean picking) {
        return new DeploymentAction(id(path), "deployment.deployment_fixture.practice.content." + path,
                scope, access, layer, picking);
    }

    private static DeploymentContext context(DeploymentAction action, RoomId room, Element element) {
        return new DeploymentContext(UUID.randomUUID(), room == null ? "practice" : room.gameType(),
                action.id(), room, room == null ? "" : "r1", element);
    }

    private static void reject(Runnable create, String label) {
        try { create.run(); } catch (IllegalArgumentException expected) { checks++; return; }
        throw new AssertionError(label);
    }

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }
}
