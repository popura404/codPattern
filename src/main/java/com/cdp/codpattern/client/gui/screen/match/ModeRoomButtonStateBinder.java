package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.client.gui.modern.ActionControl;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import java.util.List;

public final class ModeRoomButtonStateBinder {
    private ModeRoomButtonStateBinder() {
    }

    public static void refresh(
            ActionControl readyButton,
            ActionControl voteStartButton,
            ActionControl voteEndButton,
            ActionControl firstTeam,
            ActionControl secondTeam,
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

    public static void apply(ActionControl readyButton, ActionControl voteStartButton, ActionControl voteEndButton,
                             ActionControl firstTeam, ActionControl secondTeam, boolean localPlayerReady,
                             boolean team, boolean ready, boolean start, boolean end) {
        apply(readyButton, voteStartButton, voteEndButton, Arrays.asList(firstTeam, secondTeam),
                localPlayerReady, team, ready, start, end);
    }

    public static void apply(ActionControl readyButton, ActionControl voteStartButton, ActionControl voteEndButton,
                             List<ActionControl> teamButtons, boolean localPlayerReady,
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

        for (ActionControl button : teamButtons) {
            if (button != null) button.active = team;
        }
    }
}
