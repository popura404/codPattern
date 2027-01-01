package com.cdp.codpattern.app.match.deployment.api;

import java.util.List;

/** Validators may impose additional map-specific constraints. */
@FunctionalInterface
public interface DeploymentValidator {
    enum Purpose { SAVE, START }
    record Issue(String code, String translationKey, List<String> args, String element, String field) {
        public Issue { args = List.copyOf(args); }
    }
    /** Check typed cells before a lossy conversion (e.g. repeated table keys to a JSON object).
     * Report blocking errors only. Never write to the supplied base, storage or world. */
    default List<Issue> validateInput(DeploymentWriter.Base base, DeploymentWriter.Candidate candidate) {
        return List.of();
    }

    List<Issue> validate(DeploymentWriter.Prepared prepared, DeploymentWriter.Candidate candidate, Purpose purpose);
}
