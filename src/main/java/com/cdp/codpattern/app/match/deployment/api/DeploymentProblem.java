package com.cdp.codpattern.app.match.deployment.api;

import java.util.*;

public record DeploymentProblem(String code, String translationKey, List<String> args, Severity severity,
                                String element, String field) {
    public enum Severity { ERROR, NOT_READY }
    public DeploymentProblem {
        args = List.copyOf(args);
        if (code.length() > 128 || translationKey.length() > 256 || args.size() > 8
                || args.stream().anyMatch(a -> a.length() > 128) || element.length() > 128 || field.length() > 128)
            throw new IllegalArgumentException("Invalid deployment issue");
    }
    public static DeploymentProblem from(DeploymentValidator.Issue i, Severity severity) {
        return new DeploymentProblem(i.code(),i.translationKey(),i.args(),severity,i.element(),i.field());
    }
}
