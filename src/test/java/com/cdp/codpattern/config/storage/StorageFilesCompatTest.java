package com.cdp.codpattern.config.storage;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class StorageFilesCompatTest {
    private StorageFilesCompatTest() {}

    public static void verify(Path root) throws Exception {
        Files.createDirectories(root);
        Path target = root.resolve("config.json");
        String original = "{\"old\":true}";
        StorageFiles.create(target, original);
        int[] attempts = {0};
        try {
            StorageFiles.write(target, "new", true, (src, dst, options) -> {
                attempts[0]++;
                throw new IOException("injected replacement failure");
            });
            throw new AssertionError("ordinary I/O failure was ignored");
        } catch (IOException expected) {
            if (attempts[0] != 1) throw new AssertionError("unexpected non-atomic fallback");
        }
        checkOriginal(target, original);
        try {
            StorageFiles.write(target, "\ud800");
            throw new AssertionError("incomplete UTF-16 should fail the temporary write");
        } catch (IOException expected) {
            checkOriginal(target, original);
        }
        for (boolean corrupt : new boolean[]{true, false}) {
            try {
                StorageFiles.write(target, "new", true, (src, dst, options) -> {
                    if (options[0] == StandardCopyOption.ATOMIC_MOVE) {
                        throw new AtomicMoveNotSupportedException(src.toString(), dst.toString(), "injected");
                    }
                    if (corrupt) {
                        Files.writeString(dst, "partial");
                    } else {
                        Files.delete(dst);
                        throw new IOException("injected failure after destination removed");
                    }
                });
                throw new AssertionError("non-atomic failure was ignored");
            } catch (IOException expected) {
                checkOriginal(target, original);
            }
        }
        StorageFiles.write(target, "retry", true, (src, dst, options) -> {
            if (options[0] == StandardCopyOption.ATOMIC_MOVE) {
                throw new AtomicMoveNotSupportedException(src.toString(), dst.toString(), "injected");
            }
            Files.move(src, dst, options);
        });
        checkOriginal(target, "retry");
        System.out.println("PASS temporary write failure, replacement failure and verified fallback/rollback");
    }

    private static void checkOriginal(Path target, String expected) throws IOException {
        try (var files = Files.list(target.getParent())) {
            if (files.count() != 1 || !expected.equals(Files.readString(target))) {
                throw new AssertionError("original changed or a temporary file leaked");
            }
        }
    }
}
