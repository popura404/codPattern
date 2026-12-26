package com.cdp.codpattern.app.match.deployment.api;

import java.util.List;

/** Validators may impose additional map-specific constraints. */
@FunctionalInterface
public interface DeploymentValidator {
    enum Purpose { SAVE, START }
    record Issue(String code, String translationKey, List<String> args, String element, String field) {
        public Issue { args = List.copyOf(args); }
    }
    List<Issue> validate(DeploymentWriter.Prepared prepared, DeploymentWriter.Candidate candidate, Purpose purpose);
}
