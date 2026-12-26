package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action;
import com.cdp.codpattern.app.match.deployment.api.DeploymentResources;
import com.cdp.codpattern.app.match.deployment.api.DeploymentResources.Placement;
import com.cdp.codpattern.app.match.deployment.api.DeploymentResources.Plan;
import com.cdp.codpattern.app.match.deployment.api.DeploymentValidator.Purpose;
import com.cdp.codpattern.app.match.deployment.api.DeploymentWriter.*;
import com.cdp.codpattern.app.match.model.RoomId;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import java.util.*;

/** Side-effect free provider checks. Ownership and world persistence require host GameTests. */
public final class PracticeResourcesTest {
    private static final DeploymentResources RESOURCES = PracticeDeployment.INSTANCE.resources().orElseThrow();
    private static final BlockPos A = new BlockPos(15, 70, 1), B = A.east();
    private static final Element DEVICE = device(A, "gold", "25");
    private static final Element POWER = new Element("supply", "power", "global", Map.of("pos", B), 0, 0, Map.of());

    public static void main(String[] args) {
        check(RESOURCES.files().equals(Map.of("fees", "deployment/fees.json")), "fixed paths");
        check(RESOURCES.blocks().get("barrel").toString().equals("minecraft:barrel"), "container kind");
        for (var layer : PracticeDeployment.INSTANCE.descriptor().layers())
            check(layer.actions().contains(Action.REPAIR) == Set.of("device", "power").contains(layer.id()),
                    "repair permissions");
        var absent = Optional.<String>empty();
        var empty = List.<Element>of();
        check(plan(empty, empty, absent).files().isEmpty(), "empty save");
        check(plan(empty, List.of(POWER), absent).files().isEmpty(), "no fee file for power");
        check(plan(List.of(DEVICE), List.of(DEVICE), absent).files().isEmpty(), "unrelated legacy edit");

        var original = List.of(DEVICE, POWER);
        var both = plan(empty, original, absent);
        check(both.before().isEmpty() && both.after().equals(List.of(
                new Placement("dispenser", "device", A), new Placement("supply", "power", B))), "full placement list");
        var fees = both.files().get("fees");
        var file = JsonParser.parseString(fees.orElseThrow()).getAsJsonObject();
        check(row(file).get("price").getAsInt() == 25 && row(file).getAsJsonArray("prices").size() == 4, "fees");
        var repaired = plan(original, original, fees, "dispenser");
        check(repaired.before().equals(repaired.after()) && repaired.files().isEmpty(), "repair without field edits");
        check(plan(original, original, absent, "dispenser").files().equals(both.files()), "repair legacy fee file");
        check(plan(original, empty, fees).files().equals(Map.of("fees", absent)), "remove last fee");

        file.addProperty("opaque", "untouched");
        row(file).add("metadata", JsonParser.parseString("{\"value\":9007199254740993,\"other\":null}"));
        var text = Optional.of(file.toString());
        var changed = List.of(device(B.east(), "barrel", "50"), POWER);
        var moved = plan(original, changed, text);
        var noPriceChange = List.of(device(B.east(), "gold", "25"), POWER);
        check(plan(original, noPriceChange, text).files().isEmpty(), "unchanged fee bytes on move");
        check(moved.before().equals(both.after()) && moved.after().contains(new Placement("dispenser", "barrel", B.east())),
                "old and new placements");
        var updated = moved.files().get("fees").orElseThrow();
        check(updated.contains("9007199254740993") && updated.contains("untouched") && updated.contains("\"other\":null"),
                "preserve extensions");
        check(plan(changed, changed, Optional.of(updated), "supply").files().isEmpty(), "power repair");
        var cleared = JsonParser.parseString(plan(original, empty, text).files().get("fees").orElseThrow()).getAsJsonObject();
        check(cleared.has("opaque") && cleared.getAsJsonObject("devices").size() == 0, "preserve extension file");

        refused(() -> plan(original, changed, text, "dispenser"), "move and repair");
        refused(() -> plan(empty, original, absent, "supply"), "repair newly added");
        refused(() -> plan(original, original, text, "not-owned"), "repair unknown id");
        refused(() -> plan(original, changed, Optional.of("{\"schemaVersion\":1,\"devices\":{}}")), "stale file");
        refused(() -> plan(original, noPriceChange, Optional.of("{\"schemaVersion\":1,\"devices\":{}}")),
                "stale file on move");
        refused(() -> plan(original, changed, Optional.of(text.get().replace("\"other\":null",
                "\"other\":null,\"other\":42"))), "duplicate opaque keys");
        refused(() -> plan(original, changed, Optional.of(text.get().replace("\"price\":25", "\"price\":26"))),
                "third-party price");
        var colliding = List.of(device(B, "barrel", "25"), POWER);
        refused(() -> plan(original, colliding, fees), "duplicate position");
        var prepared = new Prepared(new JsonObject(), new JsonObject());
        var issues = PracticeEdit.INSTANCE.validate(prepared, candidate(colliding), Purpose.SAVE);
        check(issues.stream().anyMatch(i -> i.code().equals("occupied") && i.element().equals("supply")),
                "located collision");
        System.out.println("PracticeResourcesTest OK: file plans, legacy repair, placements and conflicts");
    }

    private static JsonObject row(JsonObject doc) {
        return doc.getAsJsonObject("devices").getAsJsonObject("dispenser");
    }

    private static Element device(BlockPos pos, String material, String price) {
        return new Element("dispenser", "device", "global", Map.of("pos", pos), 0, 0, Map.of(
                "material", List.of(material), "price", List.of(price), "sector", List.of("A"),
                "prices", List.of("1","3","2","4")));
    }

    private static Candidate candidate(List<Element> after, String... repairs) {
        return new Candidate(BlockPos.ZERO, new BlockPos(32, 96, 16), after, Set.of("device", "power"), Set.of(repairs));
    }

    private static Plan plan(List<Element> before, List<Element> after, Optional<String> previous, String... repairs) {
        var base = new Base(RoomId.of("practice", "Sample"), "r1", "minecraft:overworld",
                new JsonObject(), new JsonObject(), before);
        return RESOURCES.prepare(base, candidate(after, repairs), Map.of("fees", previous));
    }

    private static void refused(Runnable action, String description) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(description);
    }

    private static void check(boolean value, String description) {
        if (!value) throw new AssertionError(description);
    }
}
