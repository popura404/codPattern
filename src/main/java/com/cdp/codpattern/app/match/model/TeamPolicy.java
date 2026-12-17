package com.cdp.codpattern.app.match.model;

public enum TeamPolicy {
    /** No team selection or team roster. Includes free-for-all. */
    NONE,
    SINGLE_COOP_TEAM,
    /** The declaring module owns the complete roster. */
    FIXED_TEAMS,
    /** Other modules may contribute teams before the catalog freezes. */
    DYNAMIC_TEAMS
}
