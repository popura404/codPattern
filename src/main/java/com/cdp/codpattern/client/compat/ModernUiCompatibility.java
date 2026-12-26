package com.cdp.codpattern.client.compat;

import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.ModList;

/** Client-side compatibility for the optional, signed Modern UI distribution. */
public final class ModernUiCompatibility {
    private static final String COMPILER = "icyllis/arc3d/compiler/";

    private ModernUiCompatibility() {
    }

    public static String resourcePath(String namespace, String path) {
        return "modernui".equals(namespace) && "font/muii18ncompat/OFL.txt".equals(path)
                ? "font/muii18ncompat/ofl.txt" : path;
    }

    static boolean compilerSubclass(String type, String parent) {
        return type.startsWith(COMPILER) && parent != null && parent.startsWith(COMPILER);
    }

    public static void prepareShaderCompiler() {
        var modernUi = ModList.get().getModFileById("modernui");
        if (modernUi == null) {
            return;
        }
        // Forge's event transformer resolves superclasses through the calling thread's
        // context loader. Arc3D compiles shaders on the common pool, which cannot see
        // game modules. Define only compiler subclasses here, without initializing them.
        var subclasses = modernUi.getFile().getScanResult().getClasses().stream()
                .filter(entry -> compilerSubclass(entry.clazz().getInternalName(),
                        entry.parent() == null ? null : entry.parent().getInternalName()))
                .map(entry -> entry.clazz().getClassName())
                .sorted().toList();
        if (subclasses.isEmpty()) {
            return;
        }
        var loader = ModernUiCompatibility.class.getClassLoader();
        var thread = Thread.currentThread();
        var previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(loader);
            for (String name : subclasses) {
                Class.forName(name, false, loader);
            }
            LogUtils.getLogger().debug("Prepared {} Arc3D compiler subclasses", subclasses.size());
        } catch (ClassNotFoundException | LinkageError ex) {
            LogUtils.getLogger().warn("Could not prepare Modern UI shader compiler classes", ex);
        } finally {
            thread.setContextClassLoader(previous);
        }
    }
}
