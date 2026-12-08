package com.indieniinja.client.game;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SaveManagerFilesystemTest {
    @TempDir Path root;

    @Test
    void roundTripsSoloStatsAndMissionWorld() throws Exception {
        SaveManager writer = manager();
        SaveData data = writer.getSaveData();
        data.playerHealth = 3;
        data.playerMaxHealth = 8;
        data.playerLevel = 4;
        data.playerXp = 72;
        data.soloCurrentHubId = "central_hub";
        data.missionWorldSeed = 1234567890123L;
        data.missionOriginHubId = "central_hub";
        assertTrue(writer.save());

        SaveManager reader = manager();
        assertEquals(SaveManager.LoadResult.OK, reader.load());
        SaveData loaded = reader.getSaveData();
        assertEquals("save-v2", loaded.version);
        assertEquals(3, loaded.playerHealth);
        assertEquals(8, loaded.playerMaxHealth);
        assertEquals(4, loaded.playerLevel);
        assertEquals(72, loaded.playerXp);
        assertEquals("central_hub", loaded.soloCurrentHubId);
        assertEquals(1234567890123L, loaded.missionWorldSeed);
        assertEquals("central_hub", loaded.missionOriginHubId);
    }

    @Test
    void toleratesUnknownFields() throws Exception {
        writeSlot("{\"currency\":17,\"futureField\":{\"nested\":true}}");
        SaveManager reader = manager();
        assertEquals(SaveManager.LoadResult.OK, reader.load());
        assertEquals(17, reader.getSaveData().currency);
    }

    @Test
    void checksumMismatchRecoversNewestValidBackup() throws Exception {
        SaveManager writer = manager();
        writer.getSaveData().currency = 11;
        assertTrue(writer.save());
        writer.getSaveData().currency = 22;
        assertTrue(writer.save());
        writer.getSaveData().currency = 33;
        assertTrue(writer.save());

        Path backups = slot().resolve("backups");
        Path[] copies;
        try (var files = Files.list(backups)) {
            copies = files.filter(p -> p.toString().endsWith(".json")).sorted().toArray(Path[]::new);
        }
        assertEquals(2, copies.length);
        assertTrue(Files.exists(Path.of(copies[1] + ".sha256")));
        Files.writeString(copies[1], "{\"currency\":99}");
        writeSlot("{\"currency\":100}");

        SaveManager reader = manager();
        assertEquals(SaveManager.LoadResult.RECOVERED_FROM_BACKUP, reader.load());
        assertTrue(reader.hasSave());
        assertEquals(11, reader.getSaveData().currency);
    }

    @Test
    void allCorruptSavesQuarantinePrimaryAndChecksum() throws Exception {
        writeSlot("{\"currency\":100}");
        String checksum = "bad checksum";
        Files.writeString(slot().resolve("savegame.sha256"), checksum);
        Path backups = Files.createDirectories(slot().resolve("backups"));
        Files.writeString(backups.resolve("savegame_20000101_000000.json"), "{\"currency\":{}}");

        SaveManager reader = manager();
        assertEquals(SaveManager.LoadResult.FAILED, reader.load());
        assertFalse(reader.hasSave());
        assertFalse(Files.exists(slot().resolve("savegame.json")));
        Path corrupt;
        try (var files = Files.list(slot())) {
            corrupt = files.filter(p -> p.getFileName().toString().matches("corrupt_.*\\.json"))
                .findFirst().orElseThrow();
        }
        assertTrue(reader.save());
        assertEquals("{\"currency\":100}", Files.readString(corrupt));
        assertEquals(checksum, Files.readString(Path.of(corrupt + ".sha256")));
    }

    @Test
    void leavesPythonLegacyFileUntouched() throws Exception {
        Path legacy = root.resolve("savegame.json");
        String pythonSave = "{\"version\":\"0.7.0\",\"signature\":\"old\",\"data\":{}}";
        Files.writeString(legacy, pythonSave);

        assertEquals(SaveManager.LoadResult.NO_SAVE, manager().load());
        assertEquals(pythonSave, Files.readString(legacy));
        assertFalse(Files.exists(slot()));
    }

    @Test
    void oldSaveLeavesStatsAbsent() throws Exception {
        writeSlot("{\"version\":\"0.10.63\",\"currency\":17,\"currentHubId\":\"lantern_heights\"}");
        SaveManager reader = manager();
        assertEquals(SaveManager.LoadResult.OK, reader.load());
        SaveData data = reader.getSaveData();
        assertEquals(17, data.currency);
        assertEquals(-1, data.playerHealth);
        assertEquals(0, data.playerMaxHealth);
        assertEquals(0, data.playerLevel);
        assertEquals(-1, data.playerXp);
        assertEquals("lantern_heights", data.soloCurrentHubId);
    }

    private SaveManager manager() {
        return new SaveManager(1, new StoryManager(), new MissionManager(Map.of()), root);
    }

    private Path slot() {
        return root.resolve("slot_1");
    }

    private void writeSlot(String content) throws Exception {
        Files.createDirectories(slot());
        Files.writeString(slot().resolve("savegame.json"), content);
    }
}
