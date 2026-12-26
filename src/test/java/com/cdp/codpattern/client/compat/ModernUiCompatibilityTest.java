package com.cdp.codpattern.client.compat;

import static com.cdp.codpattern.client.compat.ModernUiCompatibility.compilerSubclass;
import static com.cdp.codpattern.client.compat.ModernUiCompatibility.resourcePath;

public final class ModernUiCompatibilityTest {
    private ModernUiCompatibilityTest() {
    }

    public static void main(String[] args) {
        String license = "font/muii18ncompat/OFL.txt";
        require("font/muii18ncompat/ofl.txt".equals(resourcePath("modernui", license)), "license");
        require(license.equals(resourcePath("other", license)), "unrelated namespace");
        for (String other : new String[]{"font/other/OFL.txt", "font/muii18ncompat/OFL.TXT",
                "font/muii18ncompat/muii18ncompat.ttf", "font/muii18ncompat/ofl.txt", "INVALID"}) {
            require(other.equals(resourcePath("modernui", other)), other);
        }
        String root = "icyllis/arc3d/compiler/";
        require(compilerSubclass(root + "TranslationUnit", root + "tree/Node"), "compiler node");
        require(compilerSubclass(root + "analysis/SymbolUsage$1", root + "analysis/TreeVisitor"), "visitor");
        require(!compilerSubclass(root + "tree/Node", "java/lang/Object"), "plain class");
        require(!compilerSubclass(root + "tree/Node", null), "no parent");
        require(!compilerSubclass("example/Node", root + "tree/Node"), "unrelated class");
        require(!compilerSubclass(root + "tree/Node", "icyllis/arc3d/compilerextra/Node"), "package boundary");
        System.out.println("PASS Modern UI resource and compiler compatibility scope");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
