package com.cdp.codpattern.network.match;

import com.cdp.codpattern.app.match.model.MinimapArea;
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
    private final MinimapArea minimap;
    private final boolean legacyMapTail;

    public GamePhasePacket(String phase, int remainingTicks) {
        captureOrigin();
        this.phase = phase;
        this.remainingTicks = remainingTicks;
        this.actions = Map.of();
        this.scoreLimit = 0;
        this.forcedWinnerTeam = "";
        this.minimap = null;
        this.legacyMapTail = false;
    }

    /** Carry the built-in room controls with the phase that governs them, independently of vote dialogs. */
    public GamePhasePacket(ModeRuntimeStateSnapshot roomView) {
        this(roomView, 0);
    }

    public GamePhasePacket(ModeRuntimeStateSnapshot roomView, int scoreLimit) {
        this(roomView, scoreLimit, "");
    }

    public GamePhasePacket(ModeRuntimeStateSnapshot roomView, int scoreLimit, String forcedWinnerTeam) {
        this(roomView, scoreLimit, forcedWinnerTeam, null);
    }

    public GamePhasePacket(ModeRuntimeStateSnapshot roomView, MinimapArea minimap) {
        this(roomView, 0, "", minimap);
    }

    public GamePhasePacket(ModeRuntimeStateSnapshot roomView, int scoreLimit, String forcedWinnerTeam,
                           MinimapArea minimap) {
        useOrigin(ServerRoomViews.snapshotOrigin(roomView));
        this.minimap = "PLAYING".equals(roomView.phaseKey()) ? minimap : null;
        this.legacyMapTail = false;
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
        // Both protocol-20 branches used the first VarInt after actions. A map-only
        // frame has a dimension string followed by four ints. Its first character
        // cannot be the zero-length winner field in a combined frame.
        int start = buf.readerIndex();
        int first = buf.isReadable() ? buf.readVarInt() : 0;
        this.legacyMapTail = "PLAYING".equals(phase) && first > 0
                && first == buf.readableBytes() - 4 * Integer.BYTES
                && buf.getByte(buf.readerIndex()) != 0;
        if (legacyMapTail) {
            buf.readerIndex(start);
            this.minimap = MinimapArea.read(buf);
            this.scoreLimit = 0;
            this.forcedWinnerTeam = "";
            return;
        }
        this.scoreLimit = Math.max(0, first);
        String award = buf.isReadable() ? buf.readUtf(16) : "";
        if (award.isEmpty() && buf.isReadable()) award = buf.readUtf(TeamDefinition.MAX_NAME_LENGTH);
        this.forcedWinnerTeam = settlementWinner(phase, award);
        this.minimap = "PLAYING".equals(phase) && buf.isReadable() ? MinimapArea.read(buf) : null;
    }

    private static String settlementWinner(String phase, String team) {
        if (!"ENDED".equals(phase) || team == null) return "";
        return TeamRules.TIE.equals(team) || TeamDefinition.isPlayableName(team) ? team : "";
    }

    public MinimapArea minimap() {
        return minimap;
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
            if (!actions.isEmpty() || scoreLimit > 0 || !forcedWinnerTeam.isEmpty() || minimap != null) {
                buf.writeMap(actions, FriendlyByteBuf::writeEnum, FriendlyByteBuf::writeBoolean);
                if (minimap != null) {
                    if (!legacyMapTail) {
                        // Older MUI readers consume both optional winner strings before stopping.
                        buf.writeVarInt(scoreLimit);
                        buf.writeUtf("").writeUtf("");
                    }
                    minimap.write(buf);
                    return;
                }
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
        if (frame() == null || (actions.isEmpty() && scoreLimit == 0 && minimap == null)) return null;
        return new ModeRuntimeStateSnapshot(frame().context().room().encode(), phase, remainingTicks,
                scoreLimit > 0 ? List.of(TdmScoreGoal.metric(scoreLimit)) : List.of(), Map.of(), List.of(),
                frame().sequence()).withActionAvailability(actions);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            if (!acceptFrame("phase")) return;
            ClientPacketBridge.gamePhase(phase, remainingTicks, roomView(), forcedWinnerTeam, minimap);
        });
        ctx.get().setPacketHandled(true);
    }
}
