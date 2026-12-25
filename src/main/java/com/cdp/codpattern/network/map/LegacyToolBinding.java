package com.cdp.codpattern.network.map;

import com.cdp.codpattern.app.match.deployment.DeploymentSessionService;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.team.TeamDefinition;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointKind;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/** Only the explicitly selected map, team and layer. No point index or item NBT is accepted. */
public record LegacyToolBinding(UUID session, long sequence, RoomId room, String revision, String team, SpawnPointKind kind) {
    public LegacyToolBinding {
        if (sequence < 1 || session == null || room == null || revision == null || revision.isBlank()
                || revision.length() > 128 || !TeamDefinition.isPlayableName(team) || kind == null)
            throw new IllegalArgumentException("Invalid legacy tool selection");
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeUUID(session);
        buffer.writeVarLong(sequence);
        MapAdminData.writeRoom(buffer, room);
        buffer.writeUtf(revision, 128);
        buffer.writeUtf(team, TeamDefinition.MAX_NAME_LENGTH);
        buffer.writeEnum(kind);
    }

    public static LegacyToolBinding decode(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > 1024) throw new IllegalArgumentException("Oversize tool selection");
        var binding = new LegacyToolBinding(buffer.readUUID(), buffer.readVarLong(), MapAdminData.readRoom(buffer),
                buffer.readUtf(128), buffer.readUtf(TeamDefinition.MAX_NAME_LENGTH), buffer.readEnum(SpawnPointKind.class));
        if (buffer.isReadable()) throw new IllegalArgumentException("Unexpected tool selection content");
        return binding;
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        var player = ctx.get().getSender();
        if (player != null) DeploymentSessionService.bind(player, this);
        ctx.get().setPacketHandled(true);
    }
}
