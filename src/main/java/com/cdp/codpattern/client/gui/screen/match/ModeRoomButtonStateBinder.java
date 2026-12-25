package com.cdp.codpattern.client.gui.screen.match;

import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import java.util.List;

public final class ModeRoomButtonStateBinder {
    private ModeRoomButtonStateBinder() {
    }

    public static void refresh(
            Button readyButton,
            Button voteStartButton,
            Button voteEndButton,
            Button firstTeam,
            Button secondTeam,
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
        apply(readyButton, voteStartButton, voteEndButton, firstTeam, secondTeam, localPlayerReady,
                available && hasTeamSelection && ModeRoomStateEvaluator.isTeamSwitchAllowed(currentRoomState),
                available && hasReadyState && "WAITING".equals(currentRoomState),
                available && hasStartVote && ModeRoomStateEvaluator.canStartVote(currentRoomState),
                available && hasEndVote && ModeRoomStateEvaluator.canEndVote(currentRoomState));
    }

    public static void apply(Button readyButton, Button voteStartButton, Button voteEndButton,
                             Button firstTeam, Button secondTeam, boolean localPlayerReady,
                             boolean team, boolean ready, boolean start, boolean end) {
        apply(readyButton, voteStartButton, voteEndButton, Arrays.asList(firstTeam, secondTeam),
                localPlayerReady, team, ready, start, end);
    }

    public static void apply(Button readyButton, Button voteStartButton, Button voteEndButton,
                             List<Button> teamButtons, boolean localPlayerReady,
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

        for (Button button : teamButtons) {
            if (button != null) button.active = team;
        }
    }
}
