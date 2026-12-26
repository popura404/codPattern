package dev.cdp.fixture.v2;

import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.Layer;
import com.cdp.codpattern.client.gui.map.deploy.DeploymentComponents;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import java.util.*;
import java.util.function.Consumer;

/** Optional gate switch and overlay. Base editors remain available for the other attributes. */
final class GateComponent implements DeploymentComponents.Component {
    @Override public boolean edit(Layer layer, Element e, Consumer<Map<String,List<String>>> accept) {
        var fields = new LinkedHashMap<>(e.fields());
        boolean enabled = fields.getOrDefault("optional", List.of()).contains("true");
        fields.put("optional",List.of(Boolean.toString(!enabled)));
        accept.accept(fields);
        return true;
    }

    @Override public boolean render(Layer layer, Element e, GuiGraphics g, Map<String,Rect2i> anchors, boolean selected) {
        if (!selected) return false;
        int color = e.fields().getOrDefault("optional", List.of()).contains("true") ? 0xff80dec1 : 0xffffc256;
        for (var rect : anchors.values()) {
            int x = rect.getX() + rect.getWidth()/2;
            int y = rect.getY() + rect.getHeight()/2;
            g.fill(x-1,y-12,x+1,y,color);
            g.fill(x+1,y-12,x+8,y-8,0xffffffff);
        }
        return false;
    }
}
