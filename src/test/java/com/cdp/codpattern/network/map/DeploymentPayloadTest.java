package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentView;
import com.cdp.codpattern.app.match.model.RoomId;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.cdp.codpattern.network.map.DeploymentPayload.*;

/** T04, including exact encoded byte bounds in addition to object counts. */
public final class DeploymentPayloadTest {
    private static int checks;

    public static void main(String[] args) {
        roundTrip();
        malformed();
        frameLimit();
        snapshotLimit();
        System.out.println("T04 deployment payload passed " + checks + " checks");
    }

    private static DeploymentView view(List<Element> elements) {
        return new DeploymentView(RoomId.of("practice", "海峡橋"), "a".repeat(64), "f".repeat(64),
                "minecraft:overworld", new BlockPos(1, -64, -9), new BlockPos(9, 319, 4), "", elements);
    }

    private static void roundTrip() {
        var anchors = new LinkedHashMap<String, BlockPos>();
        var fields = new LinkedHashMap<String, List<String>>();
        for (int i = 0; i < 32; i++) {
            anchors.put("a" + i, new BlockPos(Integer.MAX_VALUE, Integer.MIN_VALUE, i));
            fields.put("f" + i, List.of());
        }
        fields.put("f0", Collections.nCopies(64 * 8, "12"));
        fields.put("f1", List.of("🌎".repeat(128), "例", ""));
        fields.put("f2", Collections.nCopies(64, "target"));
        var element = new Element("设施", "device", "map", anchors, 179.5f, -12.5f, fields);
        var empty = view(List.of());
        check(decode(encode(empty)).equals(empty), "empty view");
        var original = view(List.of(element));
        byte[] bytes = encode(original);
        var restored = decode(bytes);
        check(restored.equals(original), "table, lists, angles, coordinates and empty fields");
        check(Arrays.equals(encode(restored), bytes), "stable byte order");
        byte[] pair = pack(2 * MAX_ELEMENT, b -> {
            writeElement(b, element);
            writeElement(b, element);
        });
        check(unpack(pair, pair.length, b -> List.of(readElement(b), readElement(b))).equals(List.of(element, element)),
                "elements stay inside their own boundaries");
        reject(() -> unpack(pair, pair.length, DeploymentPayload::readElement), "trailing element");
        reject(() -> unpack(pair, pair.length - 1, b -> { throw new AssertionError("decoded oversize"); }), "oversize input");
        reject(() -> pack(1, b -> b.writeShort(42)), "oversize output");
    }

    private static void malformed() {
        var item = new Element("a", "l", "s", Map.of(), 0, 0, Map.of());
        byte[] header = encode(view(List.of()));
        byte[] valid = encode(view(List.of(item)));
        for (int i = 0; i < valid.length; i++) {
            int length = i;
            reject(() -> decode(Arrays.copyOf(valid, length)), "truncated snapshot " + i);
        }
        reject(() -> decode(Arrays.copyOf(valid, valid.length + 1)), "trailing snapshot data");
        reject(() -> decode(replace(valid, 0, 2)), "unknown version");
        reject(() -> decode(replace(valid, 1, 255)), "oversize text");
        reject(() -> decode(replace(valid, 3, 255)), "malformed UTF-8");
        reject(() -> decode(replace(valid, 3, 32)), "silently normalized mode");
        reject(() -> decode(replace(valid, header.length - 2, 32)), "8193 elements");
        int first = header.length;
        reject(() -> decode(replace(valid, first, 255)), "oversize element");
        reject(() -> decode(replace(valid, first + 1, 1)), "short nested element");
        byte[] trailing = Arrays.copyOf(valid, valid.length + 1);
        trailing[first + 1]++;
        reject(() -> decode(trailing), "trailing nested data");
        reject(() -> decode(replace(valid, valid.length - 2, 33)), "33 anchors");
        reject(() -> decode(replace(valid, valid.length - 1, 33)), "33 fields");
        reject(() -> decode(replace(replace(valid, first + 11, 127), first + 12, 128)), "infinite yaw");
        reject(() -> encode(view(List.of(new Element("a", "l", "s", Map.of(), 0, 0,
                Map.of("k", List.of(String.valueOf((char) 0xd800))))))), "ill-formed UTF-16");
        byte[] doubled = Arrays.copyOf(valid, valid.length + valid.length - first);
        System.arraycopy(valid, first, doubled, valid.length, valid.length - first);
        doubled[first - 1] = 2;
        reject(() -> decode(doubled), "duplicate element ID");
        var fields = new LinkedHashMap<String, List<String>>();
        fields.put("a", List.of());
        fields.put("b", List.of());
        byte[] properties = encode(view(List.of(new Element("a", "l", "s", Map.of(), 0, 0, fields))));
        reject(() -> decode(replace(properties, properties.length - 3, 'a')), "duplicate field");
        reject(() -> decode(replace(properties, properties.length - 2, 3)), "too many table entries");
        var points = new LinkedHashMap<String, BlockPos>();
        points.put("a", BlockPos.ZERO);
        points.put("b", BlockPos.ZERO);
        byte[] anchors = encode(view(List.of(new Element("a", "l", "s", points, 0, 0, Map.of()))));
        reject(() -> decode(replace(anchors, anchors.length - 14, 'a')), "duplicate anchor");
    }

    private static byte[] replace(byte[] valid, int index, int value) {
        byte[] changed = valid.clone();
        changed[index] = (byte) value;
        return changed;
    }

    /** Each field value consumes a two-byte length and 0..512 bytes of text. */
    private static Element sized(String id, int size) {
        var values = new ArrayList<String>();
        int remaining = size - (25 + id.length());
        while (remaining > 0) {
            int chunk = Math.min(514, remaining);
            if (remaining - chunk == 1) chunk--;
            values.add("x".repeat(chunk - 2));
            remaining -= chunk;
        }
        return new Element(id, "l", "s", Map.of(), 0, 0, Map.of("k", values));
    }

    private static void frameLimit() {
        var item = sized("a", MAX_ELEMENT);
        var data = pack(MAX_ELEMENT, b -> writeElement(b, item));
        check(unpack(data, MAX_ELEMENT, DeploymentPayload::readElement).equals(item), "maximum element");
        var frames = DeploymentFrame.split(UUID.randomUUID(), UUID.randomUUID(), 1, "a".repeat(64), data);
        check(frames.size() == 1 && frames.get(0).wireSize() == DeploymentFrame.LIMIT, "complete worst-case frame");
        reject(() -> encode(view(List.of(sized("a", MAX_ELEMENT + 1)))), "element exceeds one frame");
    }

    private static void snapshotLimit() {
        int available = DeploymentFrame.MAX_SNAPSHOT - encode(view(List.of())).length;
        var elements = new ArrayList<Element>(8192);
        for (int i = 0; i < 8192; i++)
            elements.add(sized("e" + i, available / 8192 + (i < available % 8192 ? 1 : 0)));
        var max = view(elements);
        byte[] bytes = encode(max);
        check(bytes.length == DeploymentFrame.MAX_SNAPSHOT && decode(bytes).equals(max), "8192 elements in exactly 4 MiB");
        reject(() -> decode(Arrays.copyOf(bytes, bytes.length + 1)), "oversize snapshot input");
        elements.set(0, sized("e0", (available + 8191) / 8192 + 1));
        reject(() -> encode(view(elements)), "oversize snapshot output");
        elements.add(sized("extra", 100));
        reject(() -> view(elements), "8193 elements on write");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }

    private static void reject(Runnable action, String label) {
        try {
            action.run();
            throw new AssertionError("Accepted " + label);
        } catch (IllegalArgumentException | IndexOutOfBoundsException expected) {
            checks++;
        }
    }
}
