package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentAction;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentComponents;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentContentPages;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentContentPages.Page;
import dev.cdp.fixture.DeploymentFixture;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Only the host can open a page. Dedicated servers never have to resolve this class. */
@Mod.EventBusSubscriber(modid = DeploymentFixture.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class PracticeClient implements DeploymentContentPages.Factory {
    private final DeploymentAction action;
    private PracticeScreen screen;

    private PracticeClient(DeploymentAction action) { this.action = action; }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            DeploymentComponents.register(ResourceLocation.fromNamespaceAndPath(DeploymentFixture.MOD_ID, "gate"),
                    new GateComponent());
            var provider = PracticeDeployment.INSTANCE;
            for (var action : provider.contentActions())
                DeploymentContentPages.register(provider.descriptor().id(), action.id(), new PracticeClient(action));
        });
    }

    @Override public Screen open(Page page) {
        if (screen != null) throw new IllegalStateException("Practice page already active");
        return screen = new PracticeScreen(page, action);
    }

    @Override public void release(Page page) {
        if (screen != null && screen.page == page) {
            screen.release();
            screen = null;
        }
    }

    private static Component text(String key, Object... args) {
        return Component.translatable(PracticeContent.PREFIX + key, args);
    }

    private static final class PracticeScreen extends Screen {
        private final Page page;
        private final PracticeDraft draft;
        private EditBox input;

        PracticeScreen(Page page, DeploymentAction action) {
            super(Component.translatable(action.translation()));
            this.page = page;
            draft = new PracticeDraft(action, page.context());
        }

        @Override protected void init() {
            int size = Math.min(280, width - 32);
            int left = (width - size) / 2;
            int middle = height / 2;
            if (draft.notes()) {
                input = addRenderableWidget(new EditBox(font, left, middle, size, 20, text("note")));
                input.setMaxLength(96);
                input.setHint(text("note"));
                input.setValue(draft.note());
                input.setResponder(draft::edit);
                setInitialFocus(input);
            } else if (draft.picking()) {
                addRenderableWidget(Button.builder(text("choose"), button -> pick())
                        .bounds(left, middle, size, 20).build());
            }
            addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, button -> onClose())
                    .bounds(left, middle + 52, size, 20).build());
        }

        private void pick() {
            if (!page.active() || !draft.canPick()) return;
            int ticket = draft.beginPick();
            page.pick(page.context().room(), true, selection -> {
                if (page.active() && draft.completePick(ticket, selection.cancelled() ? null : selection.position()))
                    page.stopPicking();
            });
        }

        @Override public void onClose() {
            if (!page.active()) return;
            if (!draft.dirty()) {
                page.finish();
                return;
            }
            page.show(new ConfirmScreen(discard -> {
                if (!page.active()) return;
                if (discard) page.finish();
                else page.show(this);
            }, text("discard_title"), text("discard_body"), text("discard"), CommonComponents.GUI_CANCEL) {
                // The integrated server must keep processing the page-close request and its reply.
                @Override public boolean isPauseScreen() { return false; }
            });
        }

        @Override public boolean isPauseScreen() { return false; }
        @Override public void tick() { if (input != null) input.tick(); }

        @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            renderBackground(graphics);
            var context = page.context();
            line(graphics, title, -72, 0xffffff);
            line(graphics, context.room() == null ? text("global") : text("room", context.room().mapName()),
                    -50, 0xc1d5e4);
            if (context.element() != null) line(graphics, text("element", context.element().id()), -35, 0xc1d5e4);
            else if (context.room() != null) line(graphics, text("revision", context.revision()), -35, 0xc1d5e4);
            if (draft.position() != null)
                line(graphics, text("position", draft.position().toShortString()), -16, 0x80dec1);
            line(graphics, !draft.notes() && !draft.picking() ? text("readonly")
                    : text(draft.dirty() ? "unsaved" : "temporary"), 30, draft.dirty() ? 0xffc256 : 0xc1d5e4);
            super.render(graphics, mouseX, mouseY, partialTick);
        }

        private void line(GuiGraphics graphics, Component label, int offset, int color) {
            String value = label.getString();
            if (font.width(value) > width - 24) value = font.plainSubstrByWidth(value, width - 36) + "…";
            graphics.drawCenteredString(font, value, width / 2, height / 2 + offset, color);
        }

        // Changing screens for picking or confirmation also runs removed(). Release only on the host callback.
        private void release() {
            draft.release();
            if (input != null) input.setValue("");
            input = null;
            setFocused(null);
            clearWidgets();
        }
    }
}
