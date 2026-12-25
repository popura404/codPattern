package com.cdp.codpattern.config.storage;

import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Filesystem primitives shared by normal saves and explicit migrations. */
public final class StorageFiles {
    private StorageFiles() {}

    public static void checkPath(Path path) throws IOException {
        Path current = path.toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isSymbolicLink(current)) throw new IOException("Symbolic link is not allowed: " + current);
            current = current.getParent();
        }
    }

    public static void write(Path target, String text) throws IOException {
        write(target, text, true, Files::move);
    }

    /** ATOMIC_MOVE may replace an existing file even without REPLACE_EXISTING. */
    public static void create(Path target, String text) throws IOException {
        write(target, text, false, Files::move);
    }

    @FunctionalInterface
    interface Move {
        void move(Path source, Path target, CopyOption... options) throws IOException;
    }

    static void write(Path target, String text, boolean replace, Move move) throws IOException {
        target = target.toAbsolutePath().normalize();
        checkPath(target);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!replace) throw new FileAlreadyExistsException(target.toString());
            if (!Files.isRegularFile(target)) throw new AccessDeniedException(target.toString());
            // A rename needs only directory permissions on some providers. Preserve the original
            // write permission check without truncating, even where isWritable is inconclusive.
            try (var ignored = Files.newByteChannel(target, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                // No writes to the original.
            }
        }
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), ".write-", ".tmp");
        try {
            Files.writeString(temp, text);
            checkPath(target);
            if (!replace) {
                publishNew(temp, target, move);
                return;
            }
            try {
                move.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                replaceWithBackup(temp, target, move);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // Serialize our own creators as some providers implement no-replace moves with a separate
    // existence check. Outside writers can still win the race. Never delete an unverified target.
    private static synchronized void publishNew(Path temp, Path target, Move move) throws IOException {
        String expected = digest(temp);
        checkPath(target);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(target.toString());
        try {
            move.move(temp, target);
            if (!expected.equals(digest(target))) throw new IOException("Creation verification failed for " + target);
        } catch (FileAlreadyExistsException collision) {
            throw collision;
        } catch (IOException failure) {
            if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) throw failure;
            throw new IOException("Cannot verify newly created file. Inspect before retrying: " + target, failure);
        }
    }

    /** Non-atomic replacement may remove its destination before failing. Keep a verified rollback copy. */
    private static void replaceWithBackup(Path temp, Path target, Move move) throws IOException {
        if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            publishNew(temp, target, move);
            return;
        }
        String expected = digest(temp);
        String previous = digest(target);
        Path backup = Files.createTempFile(target.getParent(), ".rollback-", ".bak");
        boolean retainBackup = false;
        try {
            Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
            if (!previous.equals(digest(backup))) throw new IOException("Invalid rollback copy for " + target);
            try {
                move.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                if (!expected.equals(digest(target))) throw new IOException("Replacement verification failed for " + target);
            } catch (IOException | RuntimeException failure) {
                try {
                    checkPath(target);
                    if (!Files.isRegularFile(target) || !previous.equals(digest(target))) {
                        Files.copy(backup, target, StandardCopyOption.REPLACE_EXISTING);
                        if (!previous.equals(digest(target))) throw new IOException("Rollback verification failed");
                    }
                } catch (IOException | RuntimeException restoreFailure) {
                    retainBackup = true;
                    failure.addSuppressed(new IOException("Recover original from " + backup, restoreFailure));
                }
                throw failure;
            }
        } finally {
            if (!retainBackup) Files.deleteIfExists(backup);
        }
    }

    public static String digest(Path path) throws IOException {
        checkPath(path);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var stream = Files.newInputStream(path)) {
                byte[] buffer = new byte[8192];
                int length;
                while ((length = stream.read(buffer)) >= 0) digest.update(buffer, 0, length);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
