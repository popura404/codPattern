package com.phasetranscrystal.fpsmatch.common.item;

import com.cdp.codpattern.app.match.deployment.ToolKind;
import com.phasetranscrystal.fpsmatch.common.item.tool.MapToolItem;

/** Common administration entry point; deliberately not a region-selection WorldToolItem. */
public final class MapManagementTool extends MapToolItem {
    public MapManagementTool(Properties properties) {
        super(properties, ToolKind.MANAGEMENT, "tooltip.codpattern.map_management");
    }
}
