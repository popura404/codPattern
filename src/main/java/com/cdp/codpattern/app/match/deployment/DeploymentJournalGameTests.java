package com.cdp.codpattern.app.match.deployment;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.storage.StorageFiles;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

@GameTestHolder("codpattern")
@PrefixGameTestTemplate(false)
public final class DeploymentJournalGameTests {
    @GameTest(template = "empty", batch = "deployment_journal", timeoutTicks = 200)
    public static void journalRecoveryIsIdempotent(GameTestHelper helper) throws Exception {
        var storage = ServerMapStorage.get(helper.getLevel().getServer());
        for (var mode : new String[]{"frontline", "teamdeathmatch"}) {
            var room = RoomId.of(mode, "journal-" + UUID.randomUUID());
            var registration = storage.migration().registration(mode);
            var file = storage.paths().map(registration.directory(), room.mapName()).resolve("map.json");
            String before = """
                    {"mapName":"%s","levelName":"minecraft:overworld","opaque":11,"teams":{},
                     "areaData":{"Position1":[-18,1,-20],"Position2":[14,20,90],"extra":"retain"}}
                    """.formatted(room.mapName());
            String after = before.replace("14,20,90", "17,25,82");
            var candidate = registration.readDefinition(after);
            var publication = new DeploymentPublication(file, registration, before, after, candidate, candidate);
            StorageFiles.create(file, before);
            try {
                String external = before.replace("opaque\":11", "opaque\":42");
                StorageFiles.write(file, external);
                try {
                    DeploymentJournal.restore(publication);
                    helper.assertTrue(false, "accepted a third-party write during rollback");
                } catch (IOException expected) {
                    helper.assertTrue(external.equals(Files.readString(file)), "external change overwritten");
                }
                StorageFiles.write(file, before);
                for (int stage = 0; stage <= 3; stage++) {
                    var record = DeploymentJournal.begin(storage, room, publication);
                    if (stage > 0) publication.publish();
                    if (stage == 2) Files.delete(file); // interruption in a non-atomic move
                    if (stage == 3) record.finish();
                    DeploymentJournal.recover(storage);
                    DeploymentJournal.recover(storage);
                    helper.assertTrue(Files.readString(file).equals(stage == 3 ? after : before)
                            && !storage.managementUnavailable(mode), "interruption " + stage + " in " + mode);
                }
            } finally {
                Files.deleteIfExists(file);
                Files.deleteIfExists(file.getParent());
            }
        }
        helper.succeed();
    }
}
