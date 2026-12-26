package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit;
import com.cdp.codpattern.app.match.deployment.DeploymentRange;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDelta;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDelta.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Action;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProblem;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import java.util.*;
import static com.cdp.codpattern.network.map.DeploymentPayload.*;

public final class DeploymentDeltaWire {
    private DeploymentDeltaWire() {}

    public static byte[] encode(DeploymentDelta delta) {
        return pack(DeploymentFrame.MAX_UPLOAD, b -> {
            b.writeByte(1);
            MapAdminData.writeRoom(b,delta.room());
            b.writeUtf(delta.revision(),128);
            b.writeUtf(delta.fingerprint(),128);
            var range = delta.range();
            b.writeBoolean(range != null);
            if (range != null) {
                corner(b,range.first(),range.firstHit());
                corner(b,range.second(),range.secondHit());
            }
            b.writeShort(delta.edits().size());
            for (var edit : delta.edits()) {
                b.writeEnum(edit.action());
                b.writeUtf(edit.key().section(),128);
                b.writeUtf(edit.key().layer(),128);
                b.writeUtf(edit.key().scope(),128);
                b.writeUtf(edit.key().id(),128);
                b.writeUtf(edit.relative(),128);
                b.writeShort(edit.expected());
                b.writeBoolean(edit.value() != null);
                if (edit.value() != null) writeElement(b,edit.value());
                b.writeByte(edit.hits().size());
                edit.hits().forEach((k,v) -> { b.writeUtf(k,128); DeploymentWire.writeHit(b,v); });
                b.writeByte(edit.feet().size());
                edit.feet().forEach((k,v) -> { b.writeUtf(k,128); b.writeUUID(v); });
            }
        });
    }

    public static DeploymentDelta decode(byte[] bytes) {
        return unpack(bytes,DeploymentFrame.MAX_UPLOAD,b -> {
            if (b.readUnsignedByte() != 1) throw new IllegalArgumentException("Delta version");
            var room = MapAdminData.readRoom(b);
            String revision = b.readUtf(128), fingerprint = b.readUtf(128);
            DeploymentRange range = null;
            if (b.readBoolean()) {
                var first = b.readBlockPos();
                var hit = b.readBoolean() ? DeploymentWire.readHit(b) : null;
                range = new DeploymentRange(first,b.readBlockPos(),hit,b.readBoolean() ? DeploymentWire.readHit(b) : null);
            }
            int count = b.readUnsignedShort();
            if (count > 32768 || count * 11 > b.readableBytes()) throw new IllegalArgumentException("Edit count");
            var edits = new ArrayList<Edit>(count);
            for (int i=0; i<count; i++) {
                var action = b.readEnum(Action.class);
                var key = new Key(b.readUtf(128),b.readUtf(128),b.readUtf(128),b.readUtf(128));
                var relative = b.readUtf(128);
                int expected = b.readShort();
                var value = b.readBoolean() ? readElement(b) : null;
                var hits = new LinkedHashMap<String,Hit>();
                var feet = new LinkedHashMap<String,UUID>();
                for (int n = bounded(b,32); n>0; n--)
                    if (hits.put(b.readUtf(128),DeploymentWire.readHit(b)) != null)
                        throw new IllegalArgumentException("Duplicate ray");
                for (int n = bounded(b,32); n>0; n--)
                    if (feet.put(b.readUtf(128),b.readUUID()) != null)
                        throw new IllegalArgumentException("Duplicate feet");
                edits.add(new Edit(action,key,value,relative,expected,hits,feet));
            }
            return new DeploymentDelta(room,revision,fingerprint,range,edits);
        });
    }

    private static void corner(FriendlyByteBuf b, BlockPos pos, Hit hit) {
        if (!BlockPos.of(pos.asLong()).equals(pos)) throw new IllegalArgumentException("Corner overflow");
        b.writeBlockPos(pos);
        b.writeBoolean(hit != null);
        if (hit != null) DeploymentWire.writeHit(b,hit);
    }

    private static int bounded(FriendlyByteBuf b, int max) {
        int n = b.readUnsignedByte();
        if (n>max) throw new IllegalArgumentException("Too many entries");
        return n;
    }

    public static byte[] problems(List<DeploymentProblem> issues) {
        return pack(256*1024,b -> {
            b.writeByte(Math.min(64,issues.size()));
            issues.stream().limit(64).forEach(i -> {
                b.writeUtf(i.code(),128);
                b.writeUtf(i.translationKey(),256);
                b.writeEnum(i.severity());
                b.writeUtf(i.element(),128);
                b.writeUtf(i.field(),128);
                b.writeByte(i.args().size());
                i.args().forEach(a -> b.writeUtf(a,128));
            });
        });
    }

    public static List<DeploymentProblem> problems(byte[] data) {
        return unpack(data,256*1024,b -> {
            var result = new ArrayList<DeploymentProblem>();
            for (int n=bounded(b,64); n>0; n--) {
                var code = b.readUtf(128);
                var key = b.readUtf(256);
                var severity = b.readEnum(DeploymentProblem.Severity.class);
                var element = b.readUtf(128);
                var field = b.readUtf(128);
                var args = new ArrayList<String>();
                for (int m=bounded(b,8); m>0; m--) args.add(b.readUtf(128));
                result.add(new DeploymentProblem(code,key,args,severity,element,field));
            }
            return List.copyOf(result);
        });
    }
}
