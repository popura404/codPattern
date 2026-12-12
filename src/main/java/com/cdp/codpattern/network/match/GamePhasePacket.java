package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.MinimapArea;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.network.handler.ClientPacketBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public class GamePhasePacket extends RoomViewPacket {
    private final String phase;
    private final int remainingTicks;
    private final Map<ModeCapability, Boolean> actions;
    private final MinimapArea minimap;

    public GamePhasePacket(String phase, int remainingTicks) {
        captureOrigin();
        this.phase = phase;
        this.remainingTicks = remainingTicks;
        this.actions = Map.of();
        this.minimap = null;
    }

    /** Carry the built-in room controls with the phase that governs them, independently of vote dialogs. */
    public GamePhasePacket(ModeRuntimeStateSnapshot roomView) {
        this(roomView, null);
    }

    public GamePhasePacket(ModeRuntimeStateSnapshot roomView, MinimapArea minimap) {
        useOrigin(ServerRoomViews.snapshotOrigin(roomView));
        this.minimap = minimap;
        this.phase = roomView.phaseKey();
        this.remainingTicks = roomView.remainingTimeTicks();
        this.actions = new EnumMap<>(ModeCapability.class);
        for (ModeCapability capability : ModeCapability.values()) {
            roomView.actionAvailability(capability).ifPresent(enabled -> actions.put(capability, enabled));
        }
    }

    public GamePhasePacket(FriendlyByteBuf buf) {
        this.phase = buf.readUtf();
        this.remainingTicks = buf.readInt();
        if (buf.isReadable()) readFrame(buf);
        this.actions = buf.isReadable()
                ? buf.readMap(buffer -> buffer.readEnum(ModeCapability.class), FriendlyByteBuf::readBoolean)
                : Map.of();
        this.minimap = buf.isReadable() ? MinimapArea.read(buf) : null;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(phase);
        buf.writeInt(remainingTicks);
        if (frame() != null) {
            writeFrame(buf);
            // Protocol 19 readers before 0.9.16b stop after the frame.
            if (!actions.isEmpty() || minimap != null) {
                buf.writeMap(actions, FriendlyByteBuf::writeEnum, FriendlyByteBuf::writeBoolean);
            }
            // Optional trailing data keeps the original phase + actions prefix intact.
            if (minimap != null) minimap.write(buf);
        }
    }

    public static GamePhasePacket decode(FriendlyByteBuf buf) {
        return new GamePhasePacket(buf);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (!acceptFrame("phase")) return;
            ModeRuntimeStateSnapshot roomView = actions.isEmpty() && minimap == null ? null : new ModeRuntimeStateSnapshot(
                    frame().context().room().encode(), phase, remainingTicks, List.of(), Map.of(), List.of(),
                    frame().sequence()).withActionAvailability(actions);
            ClientPacketBridge.gamePhase(phase, remainingTicks, roomView, minimap);
        });
        ctx.get().setPacketHandled(true);
    }
}
