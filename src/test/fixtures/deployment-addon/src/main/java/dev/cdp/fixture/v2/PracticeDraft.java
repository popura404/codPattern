package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentAction;
import com.cdp.codpattern.app.match.deployment.api.DeploymentContext;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import net.minecraft.core.BlockPos;

/** Page-local scratch data. No files, map edits or deployment proofs are produced. */
final class PracticeDraft {
    private final DeploymentAction action;
    private String note = "";
    private BlockPos position;
    private int request;
    private boolean pending;
    private boolean closed;

    PracticeDraft(DeploymentAction action, DeploymentContext context) {
        if (!PracticeContent.ACTIONS.contains(action) || !action.id().equals(context.action())
                || !PracticeModule.MODE.equals(context.mode())
                || (action.scope() == DeploymentAction.Scope.GLOBAL) != (context.room() == null)
                || (action.scope() == DeploymentAction.Scope.ELEMENT) != (context.element() != null)
                || context.element() != null && !action.layer().equals(context.element().layer()))
            throw new IllegalArgumentException("Mismatched practice page");
        this.action = action;
    }

    String note() { return note; }
    BlockPos position() { return position; }
    boolean dirty() { return !note.isEmpty() || position != null; }
    boolean picking() { return !closed && action.picking(); }
    boolean canPick() { return picking() && !pending; }
    boolean notes() { return !closed && action.access() == Access.SAVE && !action.picking(); }

    void edit(String text) {
        if (notes()) note = text;
    }

    int beginPick() {
        if (!canPick()) throw new IllegalStateException("Practice selection unavailable");
        pending = true;
        return ++request;
    }

    // Cancellation keeps the last confirmed point. A delayed callback cannot complete a newer request.
    boolean completePick(int ticket, BlockPos result) {
        if (!pending || request != ticket) return false;
        pending = false;
        if (result == null) return false;
        position = result.immutable();
        return true;
    }

    void release() {
        closed = true;
        pending = false;
        note = "";
        position = null;
    }
}
