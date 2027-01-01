package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.deployment.api.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentData.Element;
import com.cdp.codpattern.app.match.deployment.api.DeploymentDescriptor.*;
import com.cdp.codpattern.app.match.deployment.api.DeploymentProblem.Severity;
import com.cdp.codpattern.app.match.deployment.DeploymentSessionService.Session;
import com.cdp.codpattern.app.match.management.MapDefinitionComparison;

import com.cdp.codpattern.app.match.persistence.*;
import com.cdp.codpattern.config.storage.*;
import com.cdp.codpattern.network.map.DeploymentPayload;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import java.util.*;
import java.io.IOException;
import java.nio.file.Files;
import static com.cdp.codpattern.app.match.deployment.DeploymentResult.fail;

final class DeploymentDefinitionCommit {
    private DeploymentDefinitionCommit() {}

    static DeploymentResult execute(Session session, UUID operation, String digest, DeploymentDelta delta) {
        var state = session.extension;
        var player = session.owner;
        var room = delta.room();
        var mode = room.gameType();
        state.lastOperation = operation;
        state.problems = List.of();
        if (!DeploymentGateway.allowed(session,mode,Access.SAVE)
                || delta.range() != null && !DeploymentGateway.allowed(session,mode,Access.RESIZE)) return fail("denied");
        var known = DeploymentTransactionJournal.status(player,room,operation,digest);
        if (!known.error().equals("unknown_result")) return known;
        var view = state.base;
        if (view == null || !view.room().equals(room)) return fail("stale");
        try {
            var provider = ModeModules.catalog().deploymentProvider(mode).orElseThrow();
            if (!(ModeMapPersistenceRegistry.find(mode).orElse(null) instanceof ModeMapMutationProvider codec)
                    || provider.writer().isEmpty()) return fail("unsupported");
            var map = FPSMCore.getInstance().getMapByTypeWithName(mode,room.mapName()).orElse(null);
            if (map == null || map.getServerLevel() != player.serverLevel()) return fail("stale");
            var current = DeploymentGateway.capture(session,room);
            if (!current.blocked().isEmpty()) return fail("write_blocked");
            if (!current.equals(view)) return fail("stale");
            var range = delta.range();
            if (range != null) {
                var a = DeploymentValidation.corner(player,view.first(),range.first(),range.firstHit());
                var b = DeploymentValidation.corner(player,view.second(),range.second(),range.secondHit());
                if (!a.isEmpty() || !b.isEmpty()) return new DeploymentResult(null,"",a.isEmpty()?b:a,a.isEmpty()?"B":"A");
            }
            var usedProofs = new java.util.HashSet<java.util.UUID>();
            for (var edit : delta.edits()) for (var proof : edit.feet().values())
                if (!usedProofs.add(proof)) return fail("invalid_target");
            var result = DeploymentBatch.apply(provider.descriptor(),view,delta,
                    (layer,old,edit) -> verify(session,provider,layer,old,edit));
            verifyFinal(session, provider, delta, result);
            DeploymentPayload.encode(new DeploymentView(room,view.revision(),view.fingerprint(),view.dimension(),
                    result.first(),result.second(),"",result.elements()));
            var storage = ServerMapStorage.get(player.server);
            storage.requireAvailable(mode);
            var registration = storage.migration().registration(mode);
            var path = storage.paths().map(registration.directory(),room.mapName()).resolve("map.json");
            StorageFiles.checkPath(path);
            var original = Files.readString(path);
            var persisted = registration.readDefinition(original);
            var runtime = codec.captureDefinition(map);
            var base = new DeploymentWriter.Base(room,view.revision(),view.dimension(),persisted.deepCopy(),
                    runtime.deepCopy(),view.elements());
            var validator = provider.validator().orElseThrow();
            var input = validator.validateInput(base, result);
            if (!input.isEmpty()) {
                state.problems = input.stream().limit(64).map(i -> DeploymentProblem.from(i, Severity.ERROR)).toList();
                return new DeploymentResult(null, "", "invalid_target", input.get(0).element());
            }
            var prepared = provider.writer().orElseThrow().prepare(base,result);
            var issues = validator.validate(prepared,result,DeploymentValidator.Purpose.SAVE);
            boolean invalid = !issues.isEmpty();
            if (!invalid) issues = validator.validate(prepared,result,DeploymentValidator.Purpose.START);
            var diagnostics = new ArrayList<DeploymentProblem>();
            if (!invalid) for (var element : result.elements()) {
                var layer = provider.descriptor().layer(element.layer());
                if (DeploymentBatch.badHeight(layer, element, result.first(), result.second()))
                    diagnostics.add(new DeploymentProblem("height_pending", "screen.codpattern.deploy.height_pending",
                            List.of(element.layer()), Severity.NOT_READY, element.id(), ""));
            }
            issues.stream().limit(64 - diagnostics.size()).map(i -> DeploymentProblem.from(i,
                    invalid ? Severity.ERROR : Severity.NOT_READY)).forEach(diagnostics::add);
            state.problems = List.copyOf(diagnostics);
            if (invalid) return new DeploymentResult(null,"","invalid_target",issues.get(0).element());
            var candidate = registration.prepareDefinition(room.mapName(),null,prepared.persisted().deepCopy());
            var expected = prepared.runtime().deepCopy();
            if (!protectedFields(persisted, candidate, range != null) || !protectedFields(runtime, expected, range != null))
                return fail("source_conflict");
            var resources = DeploymentResourcesPlan.prepare(provider,player.serverLevel(),base,result,path.getParent());
            if (resources.blocks().isEmpty() && resources.after().isEmpty()
                    && MapDefinitionComparison.compare(persisted,candidate).matches()
                    && MapDefinitionComparison.compare(runtime,expected).matches())
                return new DeploymentResult(room,view.revision(),"","no_changes");
            var text = new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(candidate);
            if (!MapDefinitionComparison.compare(candidate,registration.readDefinition(text)).matches())
                return fail("source_conflict");
            var file = new DeploymentPublication(path,registration,original,text,candidate,expected);
            var replacement = new DeploymentReplacement(map,codec,file);
            // The journal re-hashes the entire directory under this reservation, both before
            // preparing and before publishing. Do not add a third adjacent pre-lock scan.
            try (var reservation = storage.beginManagement(mode)) {
                var receipt = DeploymentTransactionJournal.commit(storage,reservation,player,operation,digest,
                        view,file,replacement,stage -> {
                            if (!DeploymentGateway.allowed(session, mode, Access.SAVE)
                                    || delta.range() != null && !DeploymentGateway.allowed(session, mode, Access.RESIZE))
                                throw new IOException("Deployment authorization revoked");
                        },resources);
                if (receipt.success()) state.positions.clear();
                return receipt;
            }
        } catch (DeploymentBatch.Rejected issue) {
            state.problems = List.of(issue.problem());
            return new DeploymentResult(null,"",issue.getMessage(),issue.id);
        } catch (IndexOutOfBoundsException excessive) {
            return fail("too_large");
        } catch (IOException | RuntimeException | LinkageError bad) {
            LogUtils.getLogger().warn("Rejected deployment {} on {}",operation,room,bad);
            return fail("source_conflict");
        }
    }

    /** Providers do not own map identity, management destinations or extensions on range metadata. */
    static boolean protectedFields(com.google.gson.JsonObject before, com.google.gson.JsonObject after, boolean resize) {
        for (String key : List.of("gameType", "levelName", "mapName", "matchEndTeleportPoint", "areaData")) {
            if (before.has(key) != after.has(key)) return false;
            if (!before.has(key)) continue;
            var left = before.get(key);
            var right = after.get(key);
            if (resize && "areaData".equals(key) && left.isJsonObject() && right.isJsonObject()) {
                left = left.deepCopy();
                right = right.deepCopy();
                for (var pos : List.of("Position1", "Position2")) {
                    left.getAsJsonObject().remove(pos);
                    right.getAsJsonObject().remove(pos);
                }
            }
            if (!MapDefinitionComparison.compare(left, right).matches()) return false;
        }
        return true;
    }

    /** Re-check final world geometry even when a rotation, merge or resize needs no new picking ray. */
    private static void verifyFinal(Session s, DeploymentProvider provider, DeploymentDelta delta,
                                    DeploymentWriter.Candidate result) {
        var check = new HashSet<String>();
        for (var edit : delta.edits()) {
            switch (edit.action()) {
                case MOVE, ROTATE, MERGE, REPAIR -> check.add(edit.key().id());
                default -> { }
            }
        }
        var level = s.owner.serverLevel();
        for (var e : result.elements()) {
            var layer = provider.descriptor().layer(e.layer());
            boolean retainedHeight = DeploymentBatch.badHeight(layer, e, result.first(), result.second());
            if (!retainedHeight && delta.range() == null && !check.contains(e.id())) continue;
            for (var anchor : layer.anchors().entrySet()) {
                var name = anchor.getKey();
                var pos = e.anchors().get(name);
                if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos))
                    throw new DeploymentBatch.Rejected("border", e.id(), name);
                if (retainedHeight) continue;
                var pick = anchor.getValue();
                String error = DeploymentPicking.retained(level, pos, provider.resources().isEmpty()
                        && (pick == Pick.ADJACENT || pick == Pick.ABOVE));
                if (error.isEmpty() && pick == Pick.STANDING)
                    error = DeploymentPicking.standing(level, pos, null);
                if (error.isEmpty()) error = provider.picking().check(level, layer, name, pos, null);
                if (!error.isEmpty()) throw new DeploymentBatch.Rejected(error, e.id(), name);
            }
        }
    }

    private static void verify(Session s, DeploymentProvider provider, Layer l, Element old, DeploymentDelta.Edit edit) {
        var e = edit.value();
        var player = s.owner;
        int used = 0;
        for (var anchor : l.anchors().entrySet()) {
            var name = anchor.getKey();
            var pos = e.anchors().get(name);
            if (old != null && pos.equals(old.anchors().get(name))) continue;
            var pick = anchor.getValue();
            var hit = edit.hits().get(name);
            var proof = edit.feet().get(name);
            var sample = s.extension.positions.get(proof);
            if (pick == Pick.FEET && proof == null)
                throw new DeploymentBatch.Rejected("feet_again",e.id(),name);
            if (pick != Pick.FEET && proof != null || pick == Pick.FEET && hit != null)
                throw new DeploymentBatch.Rejected("invalid_target",e.id(),name);
            boolean recorded = pick == Pick.FEET;
            String error = recorded ? sample != null && sample.base() == s.extension.base
                    && l.id().equals(sample.layer()) && name.equals(sample.anchor()) && pos.equals(sample.pos())
                    && !sample.expired(player.server.getTickCount()) ? "" : "feet_again"
                    : DeploymentPicking.verify(player,hit,pick == Pick.STANDING);
            if (error.isEmpty() && !recorded && !pos.equals(DeploymentPicking.target(pick,hit,pos))) error = "changed";
            if (error.isEmpty()) error = DeploymentPicking.destination(player,pos,pick == Pick.ADJACENT || pick == Pick.ABOVE);
            if (error.isEmpty()) error = provider.picking().check(player.serverLevel(),l,name,pos,hit);
            if (!error.isEmpty()) throw new DeploymentBatch.Rejected(error,e.id(),name);
            used++;
        }
        if (used != edit.feet().size() + edit.hits().size())
            throw new DeploymentBatch.Rejected("invalid_target",e.id(),"");
    }
}
