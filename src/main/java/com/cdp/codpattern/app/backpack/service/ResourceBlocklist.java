package com.cdp.codpattern.app.backpack.service;

import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

final class ResourceBlocklist {
    private ResourceBlocklist() { }

    // Single-item checks use the live lists without building an index for each item.
    static boolean matches(ResourceLocation id, List<String> namespaces, List<String> ids) {
        return contains(namespaces, normalize(id.getNamespace())) || contains(ids, normalize(id.toString()));
    }

    static Predicate<ResourceLocation> snapshot(List<String> namespaces, List<String> ids) {
        Set<String> blockedNamespaces = normalizedSet(namespaces);
        Set<String> blockedIds = normalizedSet(ids);
        return id -> blockedNamespaces.contains(normalize(id.getNamespace())) || blockedIds.contains(normalize(id.toString()));
    }

    private static boolean contains(List<String> values, String key) {
        if (values == null) return false;
        for (String value : values) {
            if (value != null && key.equals(normalize(value))) return true;
        }
        return false;
    }

    private static Set<String> normalizedSet(List<String> values) {
        if (values == null || values.isEmpty()) return Set.of();
        Set<String> result = new HashSet<>();
        for (String value : values) {
            if (value != null) result.add(normalize(value));
        }
        return result;
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }
}
