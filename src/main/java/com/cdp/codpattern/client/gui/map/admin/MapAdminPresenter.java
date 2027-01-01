package com.cdp.codpattern.client.gui.map.admin;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.client.gui.map.shared.DeploymentLink;
import com.cdp.codpattern.client.gui.map.admin.MapAdminView.Action;
import com.cdp.codpattern.client.gui.map.admin.MapAdminView.Intent;
import com.cdp.codpattern.client.gui.map.admin.MapAdminView.Prompt;
import com.cdp.codpattern.client.gui.map.shared.MapCatalogController;
import com.cdp.codpattern.client.gui.map.shared.MapSelectionModel;
import com.cdp.codpattern.network.map.MapAdminRequestPacket.Operation;
import com.cdp.codpattern.network.map.MapAdminResponsePacket;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;

import java.util.Objects;
import java.util.function.BooleanSupplier;

import static com.cdp.codpattern.client.gui.map.admin.MapAdminView.Action.*;
import static com.cdp.codpattern.client.gui.map.admin.MapAdminText.*;

/** Game-thread owner. A removed host never acts on queued UI events. */
public final class MapAdminPresenter {
    private final MapAdminController admin = new MapAdminController(MapSelectionModel.current(), ModNetworkChannel::sendToServer);
    private final MapCatalogController catalog = admin.catalog();
    private final TeleportController teleport = new TeleportController(catalog, ModNetworkChannel::sendToServer);
    private final MapAdminFragment fragment = new MapAdminFragment();
    private final MapAdminText text = new MapAdminText();
    private final MapDeploymentSummary deployment = new MapDeploymentSummary();
    private final Runnable close;
    private final BooleanSupplier active;
    private Prompt prompt;
    private Runnable afterGuard;
    private MapAdminView last;
    private Language language;
    private boolean disposed;
    private long input;

    public MapAdminPresenter(Runnable close, BooleanSupplier active) {
        this.close = close;
        this.active = active;
        var mc = Minecraft.getInstance();
        fragment.bind(intent -> mc.execute(() -> dispatch(intent)));
    }

    public MapAdminFragment fragment() { return fragment; }
    public boolean editing() { return fragment.editing(); }
    public void open() { admin.refresh(); publish(); }
    public void dispose() {
        disposed = true;
        deployment.clear();
        afterGuard = null;
        fragment.release();
    }

    public void tick() {
        if (disposed) return;
        boolean changed = admin.tick();
        changed |= teleport.tick();
        var window = Minecraft.getInstance().getWindow();
        if (changed || language != Language.getInstance() || window.getWidth() != last.width()
                || window.getHeight() != last.height()) publish();
    }

    public void accept(MapAdminResponsePacket response) {
        if (disposed || !catalog.session().equals(response.session())) return;
        if (!teleport.accept(response) && !admin.accept(response)) return;
        if (response.operation() == Operation.DETAIL) {
            var detail = catalog.detail();
            var room = catalog.selected();
            var modes = ModeModules.catalog();
            if (detail != null && detail.summary().roomId().equals(room)
                    && modes.deployment(room.gameType()).isEmpty() && modes.deploymentProvider(room.gameType()).isPresent()) {
                deployment.load(detail, DeploymentLink::summary, () -> {
                    if (!disposed && active.getAsBoolean() && catalog.detail() == detail
                            && room.equals(catalog.selected()) && detail.revision().equals(catalog.detail().revision()))
                        publish();
                });
            } else deployment.clear();
        }
        if (teleport.active() && teleport.room() != null && !teleport.room().equals(catalog.selected()))
            teleport.close();
        publish();
    }

    private void publish() {
        if (disposed) return;
        if (language != Language.getInstance()) {
            language = Language.getInstance();
            text.localize();
        }
        if (catalog.detail() == null) deployment.clear();
        last = text.view(admin, teleport, prompt, input, deployment.forDetail(catalog.detail()));
        fragment.publish(last);
    }

    public void back() {
        if (disposed) return;
        if (prompt != null) dismiss();
        else if (!admin.busy() && !teleport.busy())
            guard(teleport.active() ? teleport::close : close);
        publish();
    }

    private void dispatch(Intent intent) {
        if (disposed || !active.getAsBoolean()) return;
        input = Math.max(input, intent.input());
        if (Objects.equals(intent.prompt(), prompt) && Objects.equals(intent.room(), last.room())
                && intent.revision().equals(last.revision()) && intent.form() == (last.form() != null)
                && (!intent.form() || intent.global() == last.form().global())) {
            if (prompt != null) answer(intent);
            else if (intent.action() == BACK) {
                back();
                return;
            } else if (!admin.busy() && !teleport.busy()) apply(intent);
        }
        publish();
    }

    private void apply(Intent intent) {
        String value = intent.value();
        switch (intent.action()) {
            case CHOOSE_MODE -> prompt = new Prompt(CHOOSE_MODE, m("choose_mode"), "");
            case SEARCH -> admin.search(value);
            case SELECT -> {
                if (intent.target() != null && catalog.visible().stream().anyMatch(row -> row.roomId().equals(intent.target())))
                    guard(() -> { teleport.close(); admin.select(intent.target()); });
            }
            case REFRESH -> guard(() -> {
                if (teleport.active()) teleport.open(teleport.room());
                else admin.refresh();
            });
            case DEFAULTS -> guard(() -> teleport.open(null));
            case END_POINT -> {
                if (admin.can(Operation.END_POINT_DETAIL)) guard(() -> teleport.open(catalog.selected()));
            }
            case NAME -> { if (last.editingName()) admin.editName(value); }
            case RENAME -> admin.rename();
            case FORCE -> danger(Operation.FORCE_END);
            case DELETE -> danger(Operation.DELETE);
            case RETRY -> danger(Operation.DELETE_RETRY);
            case CANCEL_DELETE -> danger(Operation.DELETE_CANCEL);
            case CURRENT -> teleport.current();
            case FILL -> teleport.fillDefault();
            case SAVE -> teleport.save();
            case CLEAR_POINT -> {
                if (teleport.canClear()) prompt = new Prompt(CLEAR_POINT, t("clear"),
                        t("confirm_clear", teleport.room().mapName(), teleport.room().gameType()));
            }
            case DIMENSION, X, Y, Z, YAW -> {
                Action field = intent.action();
                if (teleport.editable()) teleport.edit(field == DIMENSION ? value : teleport.dimension(),
                        field == X ? value : teleport.x(), field == Y ? value : teleport.y(),
                        field == Z ? value : teleport.z(), field == YAW ? value : teleport.yaw());
            }
            default -> { /* A dismissed overlay owns the remaining actions. */ }
        }
    }

    private void guard(Runnable next) {
        boolean dirty = teleport.active() ? teleport.dirty() : admin.dirtyName();
        if (!dirty) {
            next.run();
            return;
        }
        afterGuard = next;
        prompt = new Prompt(KEEP, m("unsaved"), teleport.active() ? t("discard_message") : m("discard_message"));
    }

    private void danger(Operation operation) {
        if (admin.prepare(operation)) prompt = text.confirmation(admin);
    }

    private void dismiss() {
        prompt = null;
        afterGuard = null;
        admin.confirm(false);
    }

    private void answer(Intent intent) {
        if (intent.action() == CANCEL) {
            dismiss();
        } else if (prompt.type() == CHOOSE_MODE && intent.action() == MODE) {
            dismiss();
            guard(() -> { teleport.close(); admin.mode(intent.value()); });
        } else if (afterGuard != null && (intent.action() == KEEP || intent.action() == DISCARD)) {
            var next = afterGuard;
            dismiss();
            if (intent.action() == DISCARD) {
                if (teleport.active()) teleport.discard();
                else admin.discardName();
            }
            next.run();
        } else if (prompt.type() == CLEAR_POINT && intent.action() == ACCEPT) {
            prompt = null;
            teleport.clear();
        } else if (intent.action() == ACCEPT && admin.confirmation() != null) {
            prompt = null;
            admin.confirm(true);
        }
    }
}
