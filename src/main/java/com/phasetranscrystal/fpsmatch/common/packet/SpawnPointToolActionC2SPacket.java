package com.phasetranscrystal.fpsmatch.common.packet;

import com.phasetranscrystal.fpsmatch.common.item.SpawnPointTool;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public class SpawnPointToolActionC2SPacket {
    public enum Action {
        REFRESH,
        SAVE_SELECTIONS,
        DELETE_SELECTED,
        CLEAR_TEAM,
        MERGE_DYNAMIC,
        ADD_AREA
    }

    private final Action action;
    private final String selectedType;
    private final String selectedMap;
    private final String selectedTeam;
    private final String selectedKind;
    private final int selectedIndex;
    private final String editMode;
    private final String selectedAreaLayer;
    private final int selectedAreaIndex;

    public SpawnPointToolActionC2SPacket(Action action, String selectedType, String selectedMap, String selectedTeam,
            String selectedKind, int selectedIndex) {
        this(
                action,
                selectedType,
                selectedMap,
                selectedTeam,
                selectedKind,
                selectedIndex,
                SpawnPointTool.EDIT_MODE_POINT,
                "",
                -1);
    }

    public SpawnPointToolActionC2SPacket(Action action, String selectedType, String selectedMap, String selectedTeam,
            String selectedKind, int selectedIndex, String editMode, String selectedAreaLayer, int selectedAreaIndex) {
        this.action = action;
        this.selectedType = selectedType;
        this.selectedMap = selectedMap;
        this.selectedTeam = selectedTeam;
        this.selectedKind = selectedKind;
        this.selectedIndex = selectedIndex;
        this.editMode = editMode;
        this.selectedAreaLayer = selectedAreaLayer;
        this.selectedAreaIndex = selectedAreaIndex;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(action);
        buf.writeUtf(selectedType);
        buf.writeUtf(selectedMap);
        buf.writeUtf(selectedTeam);
        buf.writeUtf(selectedKind);
        buf.writeVarInt(selectedIndex);
        buf.writeUtf(editMode);
        buf.writeUtf(selectedAreaLayer);
        buf.writeVarInt(selectedAreaIndex);
    }

    public static SpawnPointToolActionC2SPacket decode(FriendlyByteBuf buf) {
        return new SpawnPointToolActionC2SPacket(
                buf.readEnum(Action.class),
                buf.readUtf(),
                buf.readUtf(),
                buf.readUtf(),
                buf.readUtf(),
                buf.readVarInt(),
                buf.readUtf(),
                buf.readUtf(),
                buf.readVarInt()
        );
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> process(ctx.get().getSender()));
        ctx.get().setPacketHandled(true);
    }

    /** Compatibility codec only. No legacy index is safe to use against a new deployment revision. */
    public void process(ServerPlayer player) {
        if (player == null || !player.server.isSameThread() || !(player.getMainHandItem().getItem() instanceof SpawnPointTool)
                || !ToolAccessHelper.ensureAdminAccess(player)) return;
        player.displayClientMessage(Component.translatable("tooltip.fpsm.spawn_point_tool.ctrl_right_click"), true);
    }
}
