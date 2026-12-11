package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.app.tdm.model.TdmScoreGoal;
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
    private final int scoreLimit;

    public GamePhasePacket(String phase, int remainingTicks) {
        captureOrigin();
        this.phase = phase;
        this.remainingTicks = remainingTicks;
        this.actions = Map.of();
        this.scoreLimit = 0;
    }

    /** Carry the built-in room controls with the phase that governs them, independently of vote dialogs. */
    public GamePhasePacket(ModeRuntimeStateSnapshot roomView) {
        this(roomView, 0);
    }

    public GamePhasePacket(ModeRuntimeStateSnapshot roomView, int scoreLimit) {
        useOrigin(ServerRoomViews.snapshotOrigin(roomView));
        this.scoreLimit = Math.max(0, scoreLimit);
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
        this.scoreLimit = buf.isReadable() ? Math.max(0, buf.readVarInt()) : 0;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(phase);
        buf.writeInt(remainingTicks);
        if (frame() != null) {
            writeFrame(buf);
            // Protocol 19 readers before 0.9.16b stop after the frame.
            if (!actions.isEmpty() || scoreLimit > 0) {
                buf.writeMap(actions, FriendlyByteBuf::writeEnum, FriendlyByteBuf::writeBoolean);
                // Older action-aware readers stop after the map. Only built-in matches add a target.
                if (scoreLimit > 0) buf.writeVarInt(scoreLimit);
            }
        }
    }

    public static GamePhasePacket decode(FriendlyByteBuf buf) {
        return new GamePhasePacket(buf);
    }

    public ModeRuntimeStateSnapshot roomView() {
        if (frame() == null || (actions.isEmpty() && scoreLimit == 0)) return null;
        return new ModeRuntimeStateSnapshot(frame().context().room().encode(), phase, remainingTicks,
                scoreLimit > 0 ? List.of(TdmScoreGoal.metric(scoreLimit)) : List.of(), Map.of(), List.of(),
                frame().sequence()).withActionAvailability(actions);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (!acceptFrame("phase")) return;
            ClientPacketBridge.gamePhase(phase, remainingTicks, roomView());
        });
        ctx.get().setPacketHandled(true);
    }
}
