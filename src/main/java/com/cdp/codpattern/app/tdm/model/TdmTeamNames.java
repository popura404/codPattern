package com.cdp.codpattern.app.tdm.model;

public final class TdmTeamNames {
    private TdmTeamNames() {
    }

    public static final String KORTAC = "kortac";
    public static final String SPECGRU = "specgru";

    public static boolean isPlayableTeam(String teamName) {
        return KORTAC.equals(teamName) || SPECGRU.equals(teamName);
    }
}
