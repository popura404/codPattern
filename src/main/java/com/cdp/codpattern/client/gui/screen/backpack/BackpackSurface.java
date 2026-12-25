package com.cdp.codpattern.client.gui.screen.backpack;

import icyllis.modernui.fragment.Fragment;
import icyllis.modernui.mc.MinecraftSurfaceView;
import icyllis.modernui.util.DataSet;
import icyllis.modernui.view.LayoutInflater;
import icyllis.modernui.view.View;
import icyllis.modernui.view.ViewGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** Hosts the existing TaCZ rendering and Forge widget tree on the Minecraft render thread. */
public final class BackpackSurface extends Fragment {
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, DataSet savedInstanceState) {
        var surface = new MinecraftSurfaceView(requireContext());
        surface.setRenderer(new MinecraftSurfaceView.Renderer() {
            @Override
            public void onSurfaceChanged(int width, int height) {
                // Screen.init owns the layout and vanilla input bounds on resize.
            }

            @Override
            public void onDraw(GuiGraphics graphics, int mouseX, int mouseY, float deltaTick,
                               double guiScale, float alpha) {
                if (Minecraft.getInstance().screen instanceof BackpackCanvasScreen page
                        && page.getFragment() == BackpackSurface.this) {
                    page.drawSurface(graphics, deltaTick);
                }
            }
        });
        return surface;
    }
}
