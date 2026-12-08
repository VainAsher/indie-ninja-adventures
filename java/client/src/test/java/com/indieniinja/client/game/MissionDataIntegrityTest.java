package com.indieniinja.client.game;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MissionDataIntegrityTest {
    private static final FileHandle DATA = findData();

    static Map<String, MissionDefinition> missions() {
        return MissionDefinition.loadAll(DATA.child("missions.json"));
    }

    @Test
    void everyReachLocationHasAnAuthoredTrigger() {
        MissionLocationTriggerRegistry triggers =
            MissionLocationTriggerRegistry.load(DATA.child("mission_location_triggers.json"));
        Map<String, MissionDefinition> definitions = missions();
        assertFalse(definitions.isEmpty());
        assertTrue(triggers.size() > 0);
        var missing = triggers.findMissingReachObjectives(new MissionManager(definitions));
        assertTrue(missing.isEmpty(), () -> "Missing reach triggers: " + missing);
    }

    @Test
    void authoredStoryFlagsAreNonBlankStrings() {
        for (JsonValue mission : read(DATA.child("missions.json")).get("missions")) {
            String id = mission.getString("mission_id");
            JsonValue requirements = mission.get("unlock_requirements");
            if (requirements != null) {
                assertTrue(requirements.isArray(), id + ": unlock_requirements must be an array");
                for (JsonValue flag : requirements) {
                    assertFlag(flag, id + ": unlock_requirements");
                }
            }
            JsonValue trigger = mission.get("story_trigger");
            if (trigger != null && !trigger.isNull()) {
                assertFlag(trigger, id + ": story_trigger");
            }
        }
    }

    @Test
    void everyTalkObjectiveNamesAKnownCharacter() {
        // Fixed character IDs in GameSimulator.spawnLanternHeightsCompanions.
        Set<String> knownIds = new HashSet<>(Set.of("instructor_tai", "samson", "hazel", "sophia", "marcel"));
        for (FileHandle npc : jsonFiles("entities/npcs")) {
            knownIds.add(read(npc).getString("id"));
        }
        for (MissionDefinition mission : missions().values()) {
            for (MissionObjective objective : mission.objectives) {
                if (objective.type == ObjectiveType.TALK_TO_NPC) {
                    assertTrue(knownIds.contains(objective.location),
                        () -> mission.missionId + ": unknown NPC " + objective.location);
                }
            }
        }
    }

    @Test
    void everyMissionCompleteCutsceneTriggerNamesAKnownMission() {
        Set<String> ids = missions().keySet();
        for (FileHandle cutscene : jsonFiles("cutscenes")) {
            JsonValue triggers = read(cutscene).get("triggers");
            if (triggers == null) continue;
            for (JsonValue trigger : triggers) {
                if ("mission_complete".equals(trigger.getString("event", ""))) {
                    String id = trigger.getString("id", "");
                    assertTrue(ids.contains(id), () -> cutscene.name() + ": unknown mission " + id);
                }
            }
        }
    }

    private static void assertFlag(JsonValue flag, String context) {
        assertTrue(flag.isString() && !flag.asString().isBlank(), context + " must contain a non-blank string");
    }

    private static FileHandle[] jsonFiles(String directory) {
        FileHandle[] files = DATA.child(directory).list(".json");
        assertTrue(files.length > 0, "No JSON files in " + directory);
        return files;
    }

    private static JsonValue read(FileHandle file) {
        return new JsonReader().parse(file);
    }

    private static FileHandle findData() {
        for (File dir = new File("").getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
            File data = new File(dir, "data");
            if (new File(data, "missions.json").isFile()) return new FileHandle(data);
        }
        throw new IllegalStateException("Could not locate repository mission data");
    }
}
