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
        if (!DeploymentSources.allows(session,mode,Access.SAVE)
                || delta.range() != null && !DeploymentSources.allows(session,mode,Access.RESIZE)) return fail("denied");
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
            var prepared = provider.writer().orElseThrow().prepare(base,result);
            var validator = provider.validator().orElseThrow();

            var issues = validator.validate(prepared,result,DeploymentValidator.Purpose.SAVE);
            boolean invalid = !issues.isEmpty();
            if (!invalid) issues = validator.validate(prepared,result,DeploymentValidator.Purpose.START);
            state.problems = issues.stream().limit(64).map(i -> DeploymentProblem.from(i,
                    invalid ? Severity.ERROR : Severity.NOT_READY)).toList();
            if (invalid) return new DeploymentResult(null,"","invalid_target",issues.get(0).element());
            var candidate = registration.prepareDefinition(room.mapName(),null,prepared.persisted().deepCopy());
            var expected = prepared.runtime().deepCopy();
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
                            if (stage == DeploymentCommitService.Stage.BEFORE_WRITE
                                    && !DeploymentSources.allows(session,mode,Access.SAVE))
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
            boolean recorded = proof != null && (pick == Pick.FEET || s.binding != null);
            String error = recorded ? sample != null && sample.base() == s.extension.base
                    && l.id().equals(sample.layer()) && name.equals(sample.anchor()) && pos.equals(sample.pos())
                    && !sample.expired(player.server.getTickCount()) ? "" : "feet_again"
                    : DeploymentPicking.verify(player,hit,pick == Pick.STANDING);
            if (error.isEmpty() && !recorded && !pos.equals(DeploymentPicking.target(pick,hit,pos))) error = "changed";
            if (error.isEmpty() && recorded && pick == Pick.STANDING)
                error = DeploymentPicking.standing(player.serverLevel(),pos,null);
            if (error.isEmpty()) error = DeploymentPicking.destination(player,pos,pick == Pick.ADJACENT || pick == Pick.ABOVE);
            if (error.isEmpty()) error = provider.picking().check(player.serverLevel(),l,name,pos,hit);
            if (!error.isEmpty()) throw new DeploymentBatch.Rejected(error,e.id(),name);
            used++;
        }
        if (used != edit.feet().size() + edit.hits().size())
            throw new DeploymentBatch.Rejected("invalid_target",e.id(),"");
    }
}
