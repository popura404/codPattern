package com.cdp.codpattern.client.gui.screen;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.network.chat.Component;

public final class VoteDialogScreen extends RoomDialogScreen {
    private final BooleanConsumer callback;

    public VoteDialogScreen(BooleanConsumer callback, boolean start, String initiator, String room,
                            int requiredVotes, int totalVoters) {
        super(Component.translatable(start ? "screen.codpattern.vote_dialog.title_start"
                        : "screen.codpattern.vote_dialog.title_end"),
                Component.translatable("screen.codpattern.vote_dialog.message", initiator, room),
                Component.translatable("screen.codpattern.vote_dialog.required", requiredVotes, totalVoters),
                ActionDialogFragment.Kind.VOTE, "");
        this.callback = callback;
    }

    @Override protected void confirm(String ignored) { callback.accept(true); }
    @Override public void onClose() { callback.accept(false); }
}
