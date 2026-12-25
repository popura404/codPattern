package com.cdp.codpattern.client.gui.overlay;

import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.tdm.model.TdmTeamNames;
import com.cdp.codpattern.client.state.TeamStandings;
import net.minecraft.client.resources.language.I18n;

import java.util.Locale;

/** Keep the original HUD palette for the stock factions and honor registered labels for other teams. */
final class TeamHudStyle {
    private TeamHudStyle() {}

    static String name(TeamStandings standings, String team) {
        if (team == null || team.isBlank()) return "-";
        TeamDescriptor descriptor = standings.descriptor(team);
        String fallback = team.toUpperCase(Locale.ROOT);
        if (descriptor != null) fallback = translate(descriptor.displayNameKey(), fallback);
        if (descriptor == null || ("screen.codpattern.tdm_room.team." + team).equals(descriptor.displayNameKey())) {
            return translate("hud.codpattern.tdm.team." + team, fallback);
        }
        return fallback;
    }

    static String shortName(TeamStandings standings, String team, String fallback) {
        TeamDescriptor descriptor = standings.descriptor(team);
        return descriptor == null ? fallback : translate(descriptor.shortNameKey(), fallback);
    }

    static int accent(TeamStandings standings, String team, int fallback, boolean feed) {
        TeamDescriptor descriptor = standings.descriptor(team);
        if (TdmTeamNames.KORTAC.equals(team) && (descriptor == null || descriptor.accentColor() == 0xFFE35A5A)) {
            return feed ? 0xFFF2A28D : 0xFFE88D79;
        }
        if (TdmTeamNames.SPECGRU.equals(team) && (descriptor == null || descriptor.accentColor() == 0xFF66A6FF)) {
            return feed ? 0xFFC2E8D6 : 0xFFACDCC4;
        }
        return descriptor == null ? fallback : descriptor.accentColor() | 0xFF000000;
    }

    private static String translate(String key, String fallback) {
        if (key == null || key.isBlank()) return fallback;
        String label = I18n.get(key);
        return key.equals(label) || label.isBlank() ? fallback : label;
    }
}
