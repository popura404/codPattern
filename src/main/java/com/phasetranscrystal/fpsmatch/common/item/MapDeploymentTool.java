package com.phasetranscrystal.fpsmatch.common.item;

import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.phasetranscrystal.fpsmatch.common.item.tool.MapToolItem;

public final class MapDeploymentTool extends MapToolItem {
    public MapDeploymentTool(Properties properties) {
        super(properties, ToolKind.DEPLOYMENT, "tooltip.codpattern.map_deployment");
    }
}
