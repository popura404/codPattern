package com.cdp.codpattern.client.gui.screen.match;

import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

public final class ModeRoomButtonStateBinder {
    private ModeRoomButtonStateBinder() {
    }

    public static void refresh(
            Button readyButton,
            Button voteStartButton,
            Button voteEndButton,
            Button kortacButton,
            Button specgruButton,
            boolean hasJoinedRoom,
            boolean hasPendingAction,
            String currentRoomState,
            boolean localPlayerReady,
            boolean hasTeamSelection,
            boolean hasReadyState,
            boolean hasStartVote,
            boolean hasEndVote
    ) {
        boolean available = hasJoinedRoom && !hasPendingAction;
        apply(readyButton, voteStartButton, voteEndButton, kortacButton, specgruButton, localPlayerReady,
                available && hasTeamSelection && ModeRoomStateEvaluator.isTeamSwitchAllowed(currentRoomState),
                available && hasReadyState && "WAITING".equals(currentRoomState),
                available && hasStartVote && ModeRoomStateEvaluator.canStartVote(currentRoomState),
                available && hasEndVote && ModeRoomStateEvaluator.canEndVote(currentRoomState));
    }

    public static void apply(Button readyButton, Button voteStartButton, Button voteEndButton,
                             Button kortacButton, Button specgruButton, boolean localPlayerReady,
                             boolean team, boolean ready, boolean start, boolean end) {

        if (readyButton != null) {
            readyButton.active = ready;
            readyButton.setMessage(Component.translatable(
                    localPlayerReady ? "screen.codpattern.room.ready_cancel" : "screen.codpattern.room.ready"));
        }

        if (voteStartButton != null) {
            voteStartButton.active = start;
        }

        if (voteEndButton != null) {
            voteEndButton.active = end;
        }

        if (kortacButton != null) {
            kortacButton.active = team;
        }

        if (specgruButton != null) {
            specgruButton.active = team;
        }
    }
}
