package com.cdp.codpattern.app.match.runtime;

import com.cdp.codpattern.app.match.model.RoomId;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Server-thread start requests for generations protected by the room recovery service. */
public final class RoomStartCoordinator {
    public record Request(RoomId room, UUID generation, UUID requestId) {
        public Request {
            Objects.requireNonNull(room);
            Objects.requireNonNull(generation);
            Objects.requireNonNull(requestId);
        }
    }

    private enum Phase { PENDING, DEPLOYING, STARTED, FAILED }

    private static final class Attempt {
        final Request request;
        Phase phase = Phase.PENDING;

        Attempt(Request request) {
            this.request = request;
        }
    }

    private final BiPredicate<RoomId, UUID> validGeneration;
    private final Consumer<Request> recoverDeployment;
    private final Map<RoomId, Attempt> attempts = new HashMap<>();

    public RoomStartCoordinator(BiPredicate<RoomId, UUID> validGeneration, Consumer<Request> recoverDeployment) {
        this.validGeneration = Objects.requireNonNull(validGeneration);
        this.recoverDeployment = Objects.requireNonNull(recoverDeployment);
    }

    /** Called once per admitted vote or direct start. A new admission supersedes a pending one. */
    public Optional<Request> request(RoomId room, UUID generation) {
        if (!validGeneration.test(room, generation)) return Optional.empty();
        Attempt previous = attempts.get(room);
        if (previous != null && previous.request.generation().equals(generation)
                && previous.phase != Phase.PENDING) return Optional.empty();
        Request request = new Request(room, generation, UUID.randomUUID());
        attempts.put(room, new Attempt(request));
        return Optional.of(request);
    }

    /** Revokes only the specified pending vote. Lobby members keep their protected generation. */
    public boolean cancel(Request request) {
        Attempt attempt = current(request);
        return attempt != null && attempt.phase == Phase.PENDING && attempts.remove(request.room(), attempt);
    }

    /** Drops the token once the generation has finished recovery, including for a deleted map. */
    public void release(RoomId room, UUID generation) {
        if (validGeneration.test(room, generation)) return;
        Attempt attempt = attempts.get(room);
        if (attempt != null && attempt.request.generation().equals(generation)) attempts.remove(room, attempt);
    }

    /**
     * The mode rechecks its roster and prerequisites inside deploy. Returning false declines before
     * deployment (or after the mode has rolled it back). An exception fences the generation against
     * further deployment until the mode's recovery completes.
     */
    public boolean confirm(Request request, BooleanSupplier deploy) {
        Objects.requireNonNull(deploy);
        Attempt attempt = current(request);
        if (attempt == null) return false;
        if (attempt.phase == Phase.STARTED) return true;
        if (attempt.phase != Phase.PENDING) return false;
        attempt.phase = Phase.DEPLOYING;
        try {
            if (!deploy.getAsBoolean()) {
                attempts.remove(request.room(), attempt);
                return false;
            }
            attempt.phase = Phase.STARTED;
            return true;
        } catch (RuntimeException | LinkageError failure) {
            attempt.phase = Phase.FAILED;
            try {
                recoverDeployment.accept(request);
            } catch (RuntimeException | LinkageError recoveryFailure) {
                failure.addSuppressed(recoveryFailure);
            }
            throw failure;
        }
    }

    private Attempt current(Request request) {
        if (!validGeneration.test(request.room(), request.generation())) return null;
        Attempt attempt = attempts.get(request.room());
        return attempt != null && attempt.request.equals(request) ? attempt : null;
    }
}
