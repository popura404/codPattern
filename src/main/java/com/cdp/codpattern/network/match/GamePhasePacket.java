package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.service.ServerRoomViews;
import com.cdp.codpattern.app.tdm.model.TdmScoreGoal;
import com.cdp.codpattern.app.match.team.TeamRules;
import com.cdp.codpattern.app.match.team.TeamDefinition;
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
    private final String forcedWinnerTeam;

    public GamePhasePacket(String phase, int remainingTicks) {
        captureOrigin();
        this.phase = phase;
        this.remainingTicks = remainingTicks;
        this.actions = Map.of();
        this.scoreLimit = 0;
        this.forcedWinnerTeam = "";
    }

    /** Carry the built-in room controls with the phase that governs them, independently of vote dialogs. */
    public GamePhasePacket(ModeRuntimeStateSnapshot roomView) {
        this(roomView, 0);
    }

    public GamePhasePacket(ModeRuntimeStateSnapshot roomView, int scoreLimit) {
        this(roomView, scoreLimit, "");
    }

    public GamePhasePacket(ModeRuntimeStateSnapshot roomView, int scoreLimit, String forcedWinnerTeam) {
        useOrigin(ServerRoomViews.snapshotOrigin(roomView));
        this.scoreLimit = Math.max(0, scoreLimit);
        this.phase = roomView.phaseKey();
        this.forcedWinnerTeam = settlementWinner(phase, forcedWinnerTeam);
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
        String award = buf.isReadable() ? buf.readUtf(16) : "";
        if (award.isEmpty() && buf.isReadable()) award = buf.readUtf(TeamDefinition.MAX_NAME_LENGTH);
        this.forcedWinnerTeam = settlementWinner(phase, award);
    }

    private static String settlementWinner(String phase, String team) {
        if (!"ENDED".equals(phase) || team == null) return "";
        return TeamRules.TIE.equals(team) || TeamDefinition.isPlayableName(team) ? team : "";
    }

    public String forcedWinnerTeam() {
        return forcedWinnerTeam;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(phase);
        buf.writeInt(remainingTicks);
        if (frame() != null) {
            writeFrame(buf);
            // Protocol 19 readers before 0.9.16b stop after the frame.
            if (!actions.isEmpty() || scoreLimit > 0 || !forcedWinnerTeam.isEmpty()) {
                buf.writeMap(actions, FriendlyByteBuf::writeEnum, FriendlyByteBuf::writeBoolean);
                // Append the award only to ENDED frames. Score-based matches keep their wire format.
                if (scoreLimit > 0 || !forcedWinnerTeam.isEmpty()) buf.writeVarInt(scoreLimit);
                if (forcedWinnerTeam.length() > 16) {
                    // Keep the original bounded field readable by protocol 20 clients.
                    buf.writeUtf("", 16);
                    buf.writeUtf(forcedWinnerTeam, TeamDefinition.MAX_NAME_LENGTH);
                } else if (!forcedWinnerTeam.isEmpty()) {
                    buf.writeUtf(forcedWinnerTeam, 16);
                }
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
            ClientPacketBridge.gamePhase(phase, remainingTicks, roomView(), forcedWinnerTeam);
        });
        ctx.get().setPacketHandled(true);
    }
}
