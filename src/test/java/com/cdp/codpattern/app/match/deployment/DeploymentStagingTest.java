package com.cdp.codpattern.app.match.deployment;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

public final class DeploymentStagingTest {
    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("cdp-staging-test");
        var contents = new ArrayList<String>();
        for (int n=0; n<16; n++) contents.add(n==3 ? null : n+"文本".repeat(n*19));
        try {
            for (int round=0; round<4; round++) {
                var images = new ArrayList<>(contents);
                if (round!=0) images.set(round-1,"invalid UTF-16 "+(char)0xd800);
                boolean failed = false;
                try (var staging = new DeploymentStaging(root, images.size())) {
                    try { staging.prepare(images); }
                    catch (IOException e) { failed = true; }
                    if (failed != (round!=0)) throw new AssertionError("Staging failure " + round);
                    if (!failed) for (int i=0; i<images.size(); i++) {
                        var target = staging.get(i);
                        if (images.get(i) == null ? target != null : !images.get(i).equals(Files.readString(target)))
                            throw new AssertionError("Image order/content changed " + i);
                    }
                }
                try (var files=Files.list(root)) {
                    if (files.findAny().isPresent()) throw new AssertionError("Leaked staged file");
                }
            }
            var started = new java.util.concurrent.atomic.AtomicInteger();
            var pool = java.util.concurrent.Executors.newFixedThreadPool(2, task -> {
                if (started.incrementAndGet() > 1) throw new java.util.concurrent.RejectedExecutionException();
                return new Thread(task);
            });
            try (var staging = new DeploymentStaging(root,contents.size())) {
                try {
                    staging.prepare(contents,pool,2);
                    throw new AssertionError("Rejected work reported success");
                } catch (IOException expected) {
                    if (!pool.isTerminated() || staging.get(0)==null)
                        throw new AssertionError("Left a writer running after rejection");
                }
            }
        } finally { Files.delete(root); }
        System.out.println("PASS ordered staging, delete slots, invalid UTF-16, cleanup after worker errors");
    }
}
