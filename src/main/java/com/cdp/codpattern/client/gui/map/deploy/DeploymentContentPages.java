package com.cdp.codpattern.client.gui.map.deploy;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.ToolGrant;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentAction.Scope;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Access;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.client.gui.map.shared.DeploymentLink;
import com.cdp.codpattern.client.gui.map.shared.MapToolsClient;
import com.cdp.codpattern.network.map.DeploymentPages;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Physical client only. A provider supplies screens, never a second tool grant or a map writer. */
public final class DeploymentContentPages {
    private DeploymentContentPages() {}

    @FunctionalInterface
    public interface Factory {
        Screen open(Page page);
        default void release(Page page) {}
    }

    public record Selection(BlockPos position, boolean primary, boolean confirm, boolean cancelled) {}
    private static final Map<ResourceLocation, Factory> FACTORIES = new ConcurrentHashMap<>();
    private static Page current;

    public static void register(ResourceLocation providerId, ResourceLocation actionId, Factory factory) {
        boolean declared = ModeModules.catalog().deploymentProviders().values().stream()
                .filter(p -> p.descriptor().id().equals(providerId))
                .flatMap(p -> p.contentActions().stream()).anyMatch(a -> a.id().equals(actionId));
        if (!declared || FACTORIES.putIfAbsent(actionId, Objects.requireNonNull(factory)) != null)
            throw new IllegalStateException("Duplicate or undeclared content action " + providerId + "/" + actionId);
    }

    static List<DeploymentAction> actions(DeploymentWorkspace workspace) {
        if (workspace.creation() != null || workspace.loading() || workspace.writing() || current != null)
            return List.of();
        var mode = workspace.catalog().filter();
        var view = workspace.extension();
        if (mode.isEmpty() && view != null) mode = view.room().gameType();
        if (mode.isEmpty()) return List.of();
        var provider = ModeModules.catalog().deploymentProvider(mode).orElse(null);
        if (provider == null) return List.of();
        var selected = workspace.elements() == null ? null : workspace.elements().selected();
        var result = new ArrayList<DeploymentAction>();
        for (var action : provider.contentActions()) {
            if (!DeploymentLink.allows(mode, action.access()) || !FACTORIES.containsKey(action.id())) continue;
            if (action.scope() != Scope.GLOBAL && (view == null || !mode.equals(view.room().gameType())
                    || action.access() == Access.SAVE && !view.blocked().isEmpty())) continue;
            if (action.scope() == Scope.ELEMENT && (selected == null || !selected.layer().equals(action.layer()))) continue;
            result.add(action);
        }
        return List.copyOf(result);
    }

    static void open(DeploymentWorkspace workspace, DeploymentAction action, String selectedId) {
        var mc = Minecraft.getInstance();
        if (!(mc.screen instanceof DeploymentScreen parent) || parent.workspace() != workspace
                || workspace.dirty() || !actions(workspace).contains(action)) {
            workspace.message("page_unavailable");
            return;
        }
        var factory = FACTORIES.get(action.id());
        var view = action.scope() == Scope.GLOBAL ? null : workspace.extension();
        String mode = view != null ? view.room().gameType() : workspace.catalog().filter();
        if (mode.isEmpty() && workspace.extension() != null) mode = workspace.extension().room().gameType();
        var element = action.scope() == Scope.ELEMENT ? workspace.elements().selected() : null;
        if (element != null && !element.id().equals(selectedId)) {
            workspace.message("selection_lost");
            return;
        }
        var request = new DeploymentPages.Open(mode, action.id(), view == null ? null : view.room(),
                view == null ? "" : view.revision(), element == null ? "" : element.id());
        workspace.opening(true);
        if (!DeploymentLink.openPage(parent.grant(), request, (uuid, error) -> {
            workspace.opening(false);
            if (mc.screen != parent || !MapToolsClient.active(parent.grant())) return;
            if (uuid == null) {
                workspace.message(error);
                if ("timeout".equals(error)) mc.setScreen(null);
                return;
            }
            var context = new DeploymentContext(uuid, request.mode(), action.id(), request.room(), request.revision(), element);
            var page = new Page(parent, factory, context, action.picking());
            current = page;
            workspace.rememberSelection();
            parent.suspend();
            try {
                page.show(Objects.requireNonNull(factory.open(page)));
            } catch (RuntimeException | LinkageError failure) {
                LogUtils.getLogger().warn("Could not display {}", action.id(), failure);
                page.abort();
            }
        })) {
            workspace.opening(false);
            workspace.message("page_unavailable");
        }
    }

    /** One live child, including nested screens. The page id is meaningful only on the original connection. */
    public static final class Page {
        private final DeploymentScreen parent;
        private final Factory factory;
        private final DeploymentContext context;
        private final boolean picking;
        private Screen shown, editor;
        private boolean closing, starting;
        private UUID target;
        private Consumer<Selection> callback;

        private Page(DeploymentScreen parent, Factory factory, DeploymentContext context, boolean picking) {
            this.parent = parent;
            this.factory = factory;
            this.context = context;
            this.picking = picking;
        }

        public DeploymentContext context() { return context; }
        public boolean active() { return current == this && !closing && MapToolsClient.active(parent.grant()); }

        public void show(Screen screen) {
            if (!active() || starting || target != null) return;
            if (screen instanceof DeploymentScreen) throw new IllegalArgumentException("Nested deployment session");
            shown = Objects.requireNonNull(screen);
            Minecraft.getInstance().setScreen(shown);
        }

        /** Call after the child has resolved its own unsaved changes. */
        public void finish() {
            if (!active()) return;
            closing = true;
            if (!DeploymentLink.closePage(parent.grant(), context.id(), error -> {
                if (current != this) return;
                if (error.isEmpty()) resume(false);
                else if ("rate_limited".equals(error)) {
                    closing = false;
                    message(error);
                } else abort();
            })) abort();
        }

        public void pick(RoomId room, boolean inside, Consumer<Selection> accept) {
            Objects.requireNonNull(accept);
            if (!active() || !picking || starting || target != null || shown == null || room == null
                    || !context.mode().equals(room.gameType()) || context.room() != null && !room.equals(context.room())) {
                accept.accept(new Selection(null, false, false, true));
                return;
            }
            starting = true;
            callback = accept;
            if (!DeploymentLink.target(parent.grant(), new DeploymentPages.Target(context.id(), room, inside),
                    (id, error) -> {
                        if (!active()) return;
                        starting = false;
                        if (id == null) {
                            message(error);
                            cancel();
                            return;
                        }
                        target = id;
                        if (callback == null) { stopPicking(); return; }
                        editor = shown;
                        shown = new DeploymentPickScreen(this);
                        Minecraft.getInstance().setScreen(shown);
                    })) {
                starting = false;
                cancel();
            }
        }

        void click(DeploymentPickScreen screen, com.cdp.codpattern.app.match.deployment.DeploymentPicking.Hit hit,
                   boolean primary, boolean confirm) {
            if (!active() || shown != screen || target == null) return;
            UUID challenge = target;
            DeploymentLink.pick(parent.grant(), new DeploymentPages.Pick(context.id(), challenge, hit), (pos, error) -> {
                if (!active() || shown != screen || !challenge.equals(target)) return;
                if (pos == null) screen.feedback(error);
                else callback.accept(new Selection(pos, primary, confirm, false));
            });
        }

        void cancel() {
            var receiver = callback;
            stopPicking();
            if (receiver != null && active()) receiver.accept(new Selection(null, false, false, true));
        }

        public void stopPicking() {
            if (!active()) return;
            callback = null;
            if (target != null) DeploymentLink.stopPicking(parent.grant(), new DeploymentPages.Stop(context.id(), target));
            target = null;
            if (editor != null) {
                var previous = editor;
                editor = null;
                show(previous);
            }
        }

        private void message(String key) {
            var player = Minecraft.getInstance().player;
            if (player != null) player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "screen.codpattern.deploy." + key), true);
        }

        private void release() {
            current = null;
            callback = null;
            target = null;
            editor = null;
            try { factory.release(this); }
            catch (RuntimeException | LinkageError failure) {
                LogUtils.getLogger().warn("Could not release {}", context.action(), failure);
            }
        }

        private void resume(boolean revoked) {
            var mc = Minecraft.getInstance();
            if (mc.screen != shown || !MapToolsClient.active(parent.grant())) { abort(); return; }
            release();
            mc.setScreen(parent.resume());
            if (revoked) parent.workspace().message("page_revoked");
        }

        private void abort() {
            MapToolsClient.close(parent.grant());
        }
    }

    public static boolean owns(ToolGrant grant, Screen screen) {
        return current != null && current.parent.grant().equals(grant) && screen != null && screen == current.shown;
    }

    public static boolean ended(ToolGrant grant, UUID id) {
        if (current == null || !current.parent.grant().equals(grant) || !current.context.id().equals(id)) return false;
        current.resume(true);
        return true;
    }

    public static void release(ToolGrant grant) {
        var page = current;
        if (page == null || !page.parent.grant().equals(grant)) return;
        page.release();
        page.parent.abandon();
        var mc = Minecraft.getInstance();
        if (mc.screen == page.shown || mc.screen == page.parent) mc.setScreen(null);
    }

    static void reload() {
        if (current != null) MapToolsClient.close(current.parent.grant());
    }
}
