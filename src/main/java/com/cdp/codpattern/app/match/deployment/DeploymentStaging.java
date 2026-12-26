package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.config.storage.StorageFiles;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Workers receive immutable UTF-8 post-images, never live game objects or target files. */
final class DeploymentStaging implements AutoCloseable {
    private final Path directory;
    private final Path[] paths;

    DeploymentStaging(Path directory, int count) {
        this.directory = directory;
        paths = new Path[count];
    }

    Path get(int index) { return paths[index]; }

    static void force(Path temp, String text) throws IOException {
        try (var out = FileChannel.open(temp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            var bytes = StandardCharsets.UTF_8.newEncoder().encode(java.nio.CharBuffer.wrap(text));
            while (bytes.hasRemaining()) out.write(bytes);
            out.force(true);
        }
    }

    void prepare(List<String> images) throws IOException {
        int count = (int) images.stream().filter(java.util.Objects::nonNull).count();
        if (count < 3) return;
        var pool = Executors.newFixedThreadPool(Math.min(4,count), job -> {
            var worker = new Thread(job,"CDP deployment file staging");
            worker.setDaemon(true);
            return worker;
        });
        prepare(images, pool, Math.min(4,count));
    }

    void prepare(List<String> images, ExecutorService pool, int workers) throws IOException {
        var next = new AtomicInteger();
        try {
            var tasks = new CompletableFuture<?>[workers];
            Runnable stage = () -> {
                try {
                    for (int j; (j = next.getAndIncrement()) < images.size();) {
                        String text = images.get(j);
                        if (text == null) continue;
                        StorageFiles.checkPath(directory);
                        paths[j] = Files.createTempFile(directory, ".stage-", ".tmp");
                        force(paths[j],text);
                    }
                } catch (IOException e) {
                    throw new CompletionException(e);
                }
            };
            for (int i=0; i<tasks.length; i++) tasks[i] = CompletableFuture.runAsync(stage, pool);
            CompletableFuture.allOf(tasks).join();
        } catch (CompletionException | RejectedExecutionException failure) {
            throw new IOException("Cannot stage deployment", failure);
        } finally {
            // A rejected submission can leave earlier writers running. Never race them in close().
            pool.shutdown();
            boolean interrupted = false;
            while (!pool.isTerminated()) {
                try { pool.awaitTermination(1, TimeUnit.SECONDS); }
                catch (InterruptedException ignored) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    @Override public void close() throws IOException {
        IOException first = null;
        for (var p : paths) if (p != null) {
            try {
                StorageFiles.checkPath(p);
                Files.deleteIfExists(p);
            } catch (IOException failure) {
                if (first == null) first = failure;
                else first.addSuppressed(failure);
            }
        }
        if (first != null) throw first;
    }
}
